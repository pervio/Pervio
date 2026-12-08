package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.workflow.CardState
import app.pervio.core.workflow.Publications

class ReaderActions(
    val back: () -> Unit,
    val older: () -> Unit,
    val newer: () -> Unit,
    /** A report button's command, to run on the computer. */
    val action: (String) -> Unit = {},
    val dismissActionError: () -> Unit = {},
    /** Have the computer show this issue in its own browser. */
    val desktop: () -> Unit = {},
    val closeDesktop: () -> Unit = {},
    /** Open a conversation that begins by reading this issue. Null, and it is not offered. */
    val discuss: (() -> Unit)? = null,
    /** A file the issue links by its path on the computer. Null, and such a link is words. */
    val openFile: ((String) -> Unit)? = null,
)

/**
 * A publication's dated issues, one at a time, newest first (the iOS app's
 * ArchiveReaderView). The bar under the title names the issue in view and
 * turns to the one before or after; a sideways flick does the same. An issue
 * is laid out as a workflow's result is, with the spec's own folds and buttons.
 * Unlike the home page, this page says when it could not read: the issue was
 * asked for.
 */
@Composable
fun ReaderScreen(ui: ReaderUi, on: ReaderActions) {
    val pub = ui.publication ?: return
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("reader-page")) {
        PageBar(pub.name.ifEmpty { "Publication" }, "reader-back", on.back) {
            Row {
                if (ui.desktopBusy) Box(Modifier.size(40.dp, 44.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(18.dp), color = Palette.accent, strokeWidth = 2.dp) }
                else BarKey(Glyph.desktop, stringResource(R.string.pub_open_on_computer), "reader-desktop", enabled = ui.current != null, onClick = on.desktop)
                on.discuss?.let { BarKey(Glyph.bubbles, "Discuss with Claude", "reader-discuss", enabled = ui.current != null, onClick = it) }
            }
        }
        // Which issue, and the ones on either side: the left key goes back in time.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BarKey(Glyph.chevronLeft, stringResource(R.string.pub_older), "reader-older", enabled = ui.index < ui.files.size - 1, onClick = on.older)
            Text(ui.title, color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("reader-date"))
            BarKey(Glyph.chevronRight, stringResource(R.string.pub_newer), "reader-newer", enabled = ui.index > 0, onClick = on.newer)
        }
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(ui.index, ui.files.size) {
            // A clear sideways flick turns the page; anything less is scrolling.
            var dragged = 0f
            detectHorizontalDragGestures(onDragStart = { dragged = 0f }, onDragEnd = { if (dragged > 60.dp.toPx()) on.older() else if (dragged < -60.dp.toPx()) on.newer() }) { _, x -> dragged += x }
        }, contentAlignment = Alignment.Center) {
            when {
                ui.files.isEmpty() -> Text("No issues yet.", color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("reader-empty"))
                ui.loading -> CircularProgressIndicator(Modifier.size(22.dp).testTag("reader-loading"), color = Palette.secondary, strokeWidth = 2.dp)
                ui.error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Text(ui.error, color = Palette.red, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(16.dp).testTag("reader-error"))
                }
                // Each issue its own scroll: turning to another starts at its top.
                else -> key(ui.current?.file) {
                    val links = remember(on.openFile) { on.openFile?.let { ReplyLinks(it, null) } }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("reader-issue")) {
                        CompositionLocalProvider(LocalReplyLinks provides links) {
                            ReportText(ui.content, collapseSections = pub.display?.collapseSections.orEmpty(), actions = pub.actions.orEmpty(), onAction = on.action)
                        }
                    }
                }
            }
        }
    }
    ActionFeedback(ui.toast, ui.actionError, on.dismissActionError)
    ui.desktopUrl?.let { DesktopAddressSheet(it, on.closeDesktop) }
}

@Composable
private fun BarKey(glyph: ImageVector, label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(40.dp, 44.dp).alpha(if (enabled) 1f else 0.3f).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center) { Icon(glyph, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp)) }
}

/** One address, large enough to read across a desk, and one tap to copy. It is for reading: nothing here makes anything appear on the computer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopAddressSheet(url: String, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp).testTag("desktop-sheet"), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(stringResource(R.string.pub_desktop_ready), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            val shape = RoundedCornerShape(12.dp)
            SelectionContainer {
                Text(url, color = Palette.primary, fontSize = 15.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(shape).background(Palette.surface).border(0.5.dp, Palette.hairline, shape).padding(horizontal = 14.dp, vertical = 12.dp).testTag("desktop-url"))
            }
            Row(Modifier.fillMaxWidth().clip(CircleShape).background(Palette.accent).clickable { clipboard.setText(AnnotatedString(url)); copied = true }.padding(vertical = 13.dp)
                .semantics(mergeDescendants = true) {}.testTag("desktop-copy"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(if (copied) Glyph.check else Glyph.clipboard, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(if (copied) R.string.pub_copied else R.string.pub_copy_address), color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(stringResource(R.string.pub_desktop_note), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
            Text(stringResource(R.string.done), color = Palette.accent, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("desktop-done"))
        }
    }
}

// ---- the card on the home page

/** A publication with the one line of its latest issue the card shows. */
data class PublicationItem(val publication: ArchivePublication, val preview: String)

/**
 * A publication on the home page: its name, the date of its latest issue, one
 * line from it. A small strip, not a banner. Fresh today, it says NEW; when
 * today's run failed, it says so and offers to print again — a key of its own
 * inside a card that otherwise opens the reader.
 */
@Composable
internal fun PublicationCard(item: PublicationItem, reprinting: Boolean, onOpen: () -> Unit, onReprint: () -> Unit, modifier: Modifier = Modifier) {
    val pub = item.publication
    val state = Publications.cardState(pub)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surface).clickable(onClick = onOpen).padding(14.dp).testTag("publication-card"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pub.name.ifEmpty { stringResource(R.string.wf_publication_badge) }, color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (state == CardState.FreshToday) Text("NEW", color = Palette.primary, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(Palette.accentDeep).padding(horizontal = 6.dp, vertical = 2.dp).testTag("publication-new"))
            Spacer(Modifier.weight(1f))
            pub.files.firstOrNull()?.let { Text(Publications.issueTitle(it.file), color = Palette.secondary, fontSize = 11.sp, modifier = Modifier.testTag("publication-date")) }
        }
        if (item.preview.isNotEmpty()) Text(item.preview, color = Palette.secondary, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("publication-preview"))
        if (state == CardState.MissedToday) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Glyph.warning, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(12.dp))
                Text(stringResource(R.string.pub_missed_issue), color = Palette.orange, fontSize = 12.sp, modifier = Modifier.weight(1f).testTag("publication-missed"))
                if (reprinting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.testTag("publication-reprinting")) {
                    CircularProgressIndicator(Modifier.size(11.dp), color = Palette.secondary, strokeWidth = 1.5.dp)
                    Text(stringResource(R.string.pub_reprinting), color = Palette.secondary, fontSize = 12.sp)
                } else PillKey(null, stringResource(R.string.pub_reprint), Palette.accent, "publication-reprint", onReprint)
            }
            pub.lastError?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Text(stringResource(R.string.pub_read_cue), color = Palette.accent, fontSize = 12.sp)
    }
}
