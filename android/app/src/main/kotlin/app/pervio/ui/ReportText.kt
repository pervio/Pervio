package app.pervio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.workflow.ActionCommand
import app.pervio.core.workflow.CompiledAction
import app.pervio.core.workflow.Figures
import app.pervio.core.workflow.ReportBlock
import app.pervio.core.workflow.ReportMarkdown
import app.pervio.core.workflow.ReportPiece
import app.pervio.core.workflow.ReportSegment
import app.pervio.core.workflow.WorkflowAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * A workflow's report — a finished run's result, a publication's dated issue —
 * laid out as the iOS app lays one out (RichMessageText.swift, report style):
 * headings a size step further apart than a conversation's, each `##` section
 * on a faint card, a line that is only an address as a small key, a line of
 * figures set small. Sections the spec names ([collapseSections]) are folded
 * behind one line. Where a block's text is caught by one of the spec's
 * [actions], a small key at its end opens that action's words; picking one
 * hands [onAction] the command to run on the computer, every part of it that
 * came from the report quoted as one word.
 *
 * The blocks are read by `ReportMarkdown`, which is held to the same file the
 * computer's own reader is: a button here sits where it sits there.
 */
@Composable
fun ReportText(text: String, modifier: Modifier = Modifier, collapseSections: List<String> = emptyList(), actions: List<WorkflowAction> = emptyList(), onAction: ((String) -> Unit)? = null) {
    val detailsWord = stringResource(R.string.report_details)
    val context = LocalContext.current
    val compiled = remember(actions) { CompiledAction.compile(actions) }
    val segments = remember(text) { ReportMarkdown.segments(text) }
    Column(modifier.testTag("report"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (segment in segments) when (segment) {
            is ReportSegment.Prose -> {
                val sections = remember(segment.text, collapseSections, detailsWord) {
                    val blocks = ReportMarkdown.parse(segment.text, detailsWord)
                    ReportMarkdown.sections(ReportMarkdown.collapsed(blocks, collapseSections) { context.getString(R.string.report_expand_entries, it) })
                }
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (section in sections) {
                        val shape = RoundedCornerShape(14.dp)
                        Column(if (section.card) Modifier.fillMaxWidth().clip(shape).background(Palette.surface.copy(alpha = 0.55f)).padding(14.dp).testTag("report-card") else Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            section.blocks.forEachIndexed { i, block -> Block(block, compiled, onAction, first = i == 0) }
                        }
                    }
                }
            }
            is ReportSegment.Code -> Mono(segment.content, "report-code")
            is ReportSegment.Math -> MathBlock(segment.latex, Palette.primary) { Mono(segment.latex, "math-block") }
        }
    }
}

@Composable
private fun Mono(text: String, tag: String) {
    SelectionContainer {
        Text(text, color = Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.surface).padding(horizontal = 12.dp, vertical = 10.dp).testTag(tag))
    }
}

@Composable
private fun words(s: String): androidx.compose.ui.text.AnnotatedString {
    val links = LocalReplyLinks.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 16.sp.toPx() }
    // Inline formulas, typeset where they can be (the same test a reply's text uses).
    val typesets: (String) -> Boolean = remember(context, px) { { latex -> MathText.image(context, latex, px, display = false, color = android.graphics.Color.WHITE) != null } }
    return remember(s, links) { ReplyMarkdown.inline(s, Palette.primary, Palette.accent, links, typesets) }
}

@Composable
private fun Block(block: ReportBlock, actions: List<CompiledAction>, onAction: ((String) -> Unit)?, first: Boolean) {
    when (block) {
        is ReportBlock.Heading -> {
            val (size, weight) = when (block.level) { 1 -> 24 to FontWeight.Bold; 2 -> 19 to FontWeight.SemiBold; 3 -> 17 to FontWeight.SemiBold; else -> 15 to FontWeight.SemiBold }
            // More air above a heading, except at the top of its own card, whose edge already gives it.
            val top = if (first) 0 else when (block.level) { 1, 2 -> 12; 3 -> 10; else -> 8 }
            WithMenu(block.text, actions, onAction, Modifier.padding(top = top.dp)) {
                SelectionContainer(it) { MText(words(block.text), color = Palette.primary, fontSize = size.sp, lineHeight = (size + 7).sp, fontWeight = weight, modifier = Modifier.testTag("report-heading")) }
            }
        }
        is ReportBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.testTag("report-list")) {
            block.items.forEachIndexed { i, item ->
                // The menu hangs off THIS row's text: one row can carry one paper's while the next carries another's.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (block.ordered) "${block.start + i}." else "•", color = Palette.secondary, fontSize = 16.sp, lineHeight = 23.sp)
                    SelectionContainer(Modifier.weight(1f)) { MText(words(item), color = Palette.primary, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.testTag("report-item")) }
                    ActionMenuKey(item, actions, onAction)
                }
            }
        }
        is ReportBlock.Quote -> WithMenu(block.text, actions, onAction) {
            Row(it.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(1.5.dp)).background(Palette.secondary.copy(alpha = 0.5f)))
                SelectionContainer { MText(words(block.text), color = Palette.secondary, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.testTag("report-quote")) }
            }
        }
        ReportBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(Palette.hairline))
        is ReportBlock.Paragraph -> {
            val pieces = remember(block.text) { ReportMarkdown.pieces(block.text) }
            // A paragraph that was only a template's own mark shows nothing, and leaves no gap.
            if (pieces.isNotEmpty()) WithMenu(block.text, actions, onAction) { Paragraph(pieces, it) }
        }
        is ReportBlock.Table -> WithMenu(ReportMarkdown.tableText(block.headers, block.rows), actions, onAction) {
            Box(it) { ReportTable(TextBlock.Table(block.headers, block.rows)) }
        }
        is ReportBlock.Image -> ReportFigure(block.alt, block.url)
        is ReportBlock.Details -> Fold(block, actions, onAction)
    }
}

@Composable
private fun Paragraph(pieces: List<ReportPiece>, modifier: Modifier) {
    val open = LocalUriHandler.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (piece in pieces) when (piece) {
            is ReportPiece.Text -> SelectionContainer { MText(words(piece.text), color = Palette.primary, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.testTag("report-paragraph")) }
            // A line that was nothing but an address: the same place to go, named for where it leads.
            is ReportPiece.Link -> Text(piece.label, color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(CircleShape).background(Palette.secondary.copy(alpha = 0.15f)).clickable { runCatching { open.openUri(piece.url) } }
                    .padding(horizontal = 9.dp, vertical = 4.dp).testTag("report-link"))
            is ReportPiece.Data -> MText(words(piece.text), color = Palette.secondary, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("report-data"))
        }
    }
}

/** [content] with the action's key after it, when [text] is caught by one. With no catch the content is laid out exactly as it would be alone. */
@Composable
private fun WithMenu(text: String, actions: List<CompiledAction>, onAction: ((String) -> Unit)?, modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    val hit = remember(text, actions) { if (onAction == null) null else CompiledAction.firstHit(text, actions) }
    if (hit == null) content(modifier) else Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        content(Modifier.weight(1f))
        ActionMenuKey(text, actions, onAction)
    }
}

/**
 * The way into a report's action: a small key, tapped. (Tapped and not held:
 * holding text down belongs to selecting it.) It shows nothing when [text] is
 * caught by no action, or when the page has nowhere to send a command.
 */
@Composable
private fun ActionMenuKey(text: String, actions: List<CompiledAction>, onAction: ((String) -> Unit)?) {
    if (onAction == null || actions.isEmpty()) return
    val hit = remember(text, actions) { CompiledAction.firstHit(text, actions) } ?: return
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.report_rate)
    Box {
        Box(Modifier.clip(CircleShape).background(Palette.secondary.copy(alpha = 0.18f)).clickable { open = true }.padding(horizontal = 9.dp, vertical = 6.dp)
            .semantics { contentDescription = label }.testTag("report-action")) {
            Icon(Glyph.thumbUp, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(15.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in hit.action.menu) {
                DropdownMenuItem(text = { Text(choice, color = Palette.primary) }, modifier = Modifier.testTag("report-action-choice"),
                    onClick = { open = false; onAction(ActionCommand.build(hit.action.run, hit.groups, choice)) })
            }
        }
    }
}

/** A part folded behind one line, closed until it is tapped. What is inside keeps its own buttons. */
@Composable
private fun Fold(block: ReportBlock.Details, actions: List<CompiledAction>, onAction: ((String) -> Unit)?) {
    var open by rememberSaveable(block.summary) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp).testTag("report-fold"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MText(words(block.summary), color = Palette.secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(if (open) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(12.dp))
        }
        if (open) Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            block.blocks.forEachIndexed { i, inner -> Block(inner, actions, onAction, first = i == 0) }
        }
    }
}

// ---- a paper's own figure

/**
 * Pictures a report shows, kept on the phone once had (the iOS app's
 * FigureStore). Only ever from arxiv.org — the reader of a report makes a
 * picture of nothing else. Where one comes from, in order: the phone's own
 * copy; the computer's, over the connection the reader already holds (it
 * fetched every figure when it printed the issue, and a phone on a poor line
 * can wait on arxiv for a long time); arxiv itself.
 */
internal object ReportImages {
    /** The computer's copies, by paper id, in one round trip. Set by a page that holds a connection, while it is in view. */
    @Volatile var lane: (suspend (ids: List<String>) -> Map<String, ByteArray>)? = null

    private fun dir(cache: File) = File(cache, "report-figures").apply { mkdirs() }
    /** A figure is kept under its paper's id, which is how the computer names it too; any other picture under a name made from its address. */
    private fun name(url: String) = Figures.paperId(url) ?: MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    fun usage(cache: File): Long = dir(cache).listFiles()?.sumOf { it.length() } ?: 0
    fun clear(cache: File) { dir(cache).listFiles()?.forEach { it.delete() } }

    /** Pictures not looked at for [maxAgeDays] go; if what is left is still over [maxBytes], the longest unlooked-at go next. */
    fun trim(cache: File, maxBytes: Long = 500L * 1024 * 1024, maxAgeDays: Long = 90, now: Long = System.currentTimeMillis()) {
        val files = dir(cache).listFiles()?.toList() ?: return
        val cutoff = now - maxAgeDays * 24 * 3600 * 1000
        files.filter { it.lastModified() < cutoff }.forEach { it.delete() }
        val kept = files.filter { it.lastModified() >= cutoff && it.exists() }.sortedBy { it.lastModified() }.toMutableList()
        var total = kept.sumOf { it.length() }
        while (total > maxBytes && kept.isNotEmpty()) { val oldest = kept.removeAt(0); total -= oldest.length(); oldest.delete() }
    }

    private fun keep(cache: File, id: String, data: ByteArray): Boolean {
        if (!Figures.looksComplete(data)) return false
        val file = File(dir(cache), id)
        val part = File(file.path + ".part")
        part.writeBytes(data)
        return part.renameTo(file)
    }

    /** Bring a whole issue's figures from the computer in one go, so that scrolling meets pictures already here. */
    suspend fun prefetch(cache: File, ids: List<String>) = withContext(Dispatchers.IO) {
        val fetch = lane ?: return@withContext
        val missing = ids.filter { !File(dir(cache), it).isFile }
        if (missing.isEmpty()) return@withContext
        runCatching { for ((id, data) in fetch(missing)) keep(cache, id, data) }
    }

    /** The picture at [url], or null when it cannot be had. */
    suspend fun load(cache: File, url: String): Bitmap? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://arxiv.org/")) return@withContext null
        val file = File(dir(cache), name(url))
        runCatching {
            if (file.isFile && !Figures.looksComplete(file.readBytes())) file.delete()   // half a picture is not a picture
            if (!file.isFile) Figures.paperId(url)?.let { id -> lane?.let { fetch -> runCatching { fetch(listOf(id))[id] }.getOrNull()?.let { keep(cache, id, it) } } }
            if (!file.isFile) {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000; connection.readTimeout = 30_000
                try {
                    if (connection.responseCode != 200) return@runCatching null
                    // A picture, and one of a size a page would show: not whatever the address happens to serve.
                    val bytes = connection.inputStream.use { it.readNBytes(MAX_BYTES + 1) }
                    if (bytes.size > MAX_BYTES || !keep(cache, file.name, bytes)) return@runCatching null
                } finally { connection.disconnect() }
            }
            file.setLastModified(System.currentTimeMillis())   // looked at: the tidy-up goes by this
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: run { file.delete(); null }
        }.getOrNull()
    }

    private const val MAX_BYTES = 12 * 1024 * 1024
}

/**
 * A paper's figure in a report or a reply: no taller than a third of a page,
 * its caption under it; tapped, it fills the screen to be looked at closely.
 * One that cannot be had leaves only its caption.
 */
@Composable
internal fun ReportFigure(alt: String, url: String) {
    val cache = LocalContext.current.cacheDir
    var image by remember(url) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    var zoomed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) { image = ReportImages.load(cache, url); failed = image == null }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.padding(vertical = 2.dp).testTag("report-figure"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shown = image
        if (shown != null) Image(shown.asImageBitmap(), contentDescription = alt, contentScale = ContentScale.Fit,
            modifier = Modifier.heightIn(max = 260.dp).clip(shape).clickable { zoomed = true }.testTag("figure-image"))
        else if (!failed) Box(Modifier.fillMaxWidth().height(120.dp).clip(shape).background(Palette.secondary.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Palette.secondary, strokeWidth = 2.dp)
        }
        // A picture that could not be had leaves its caption: what it was a picture of is still worth a line.
        if (alt.isNotEmpty()) Text(alt, color = Palette.secondary, fontSize = 11.sp, lineHeight = 15.sp)
    }
    val shown = image
    if (zoomed && shown != null) FigureViewer(shown, alt) { zoomed = false }
}

/**
 * A figure filling the screen on black, as the iOS app shows one: two fingers
 * zoom it (up to five times) and move it about, two taps go between its
 * fitted size and two and a half times that, and the cross or the back
 * gesture closes it. Its caption sits at the foot.
 */
@Composable
private fun FigureViewer(bitmap: Bitmap, caption: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("figure-viewer")) {
            Image(bitmap.asImageBitmap(), contentDescription = caption, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clipToBounds()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1.01f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f }) }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
                    .testTag("figure-viewer-image"))
            Icon(Glyph.xCircle, contentDescription = stringResource(R.string.web_close), tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp, end = 14.dp)
                    .size(30.dp).clip(CircleShape).clickable(onClick = onClose).testTag("figure-viewer-close"))
            if (caption.isNotEmpty()) Text(caption, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 20.dp, end = 20.dp, bottom = 14.dp))
        }
    }
}
