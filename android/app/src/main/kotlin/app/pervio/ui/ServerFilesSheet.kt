package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ServerFs

/** Why the computer could not, in the iOS app's own words for each of its reasons. */
internal fun fsErrorWord(code: String): Int = when (code) {
    "outside" -> R.string.fs_outside
    "not-found" -> R.string.fs_not_found
    "not-dir" -> R.string.fs_not_dir
    "not-file" -> R.string.fs_not_file
    "permission" -> R.string.fs_permission
    "binary" -> R.string.fs_binary
    "unreadable" -> R.string.fs_unreadable
    else -> R.string.fs_other
}

@Composable
internal fun fsError(code: String): String = stringResource(fsErrorWord(code), code)

internal fun fileSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes + 512) / 1024} KB"
    else -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
}

/**
 * "Server files": the computer's own folders, laid out as the iOS app's
 * browser is (ServerFileBrowser). A folder opens in place; a file is attached
 * (a text file only — the computer says so when it is not); and the folder
 * being looked at can itself be handed to the conversation by its path. Names
 * that begin with a dot are kept back until asked for. The way up stops at
 * the folder this computer was added with.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerFilesSheet(listing: ServerFs.Listing, busy: Boolean, onOpen: (String?) -> Unit, onTake: (String) -> Unit,
                              onHandoff: (String) -> Unit = {}, remote: Boolean = false, header: (@Composable () -> Unit)? = null, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("files-sheet")) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 2.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.fs_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("files-done"))
            }
            header?.invoke()
            ServerFilesBody(listing, busy, onOpen, onTake, onHandoff, remote = remote)
        }
    }
}

/**
 * The browser itself, for whatever page holds it. [dirAction] names what the
 * key at the top does with the folder being looked at: null hands it to the
 * conversation (with the lines that explain that); a page that is picking a
 * folder to work in gives its own word and gets no such lines.
 */
@Composable
internal fun ColumnScope.ServerFilesBody(listing: ServerFs.Listing, busy: Boolean, onOpen: (String?) -> Unit, onTake: (String) -> Unit,
                                         onHandoff: (String) -> Unit, dirAction: String? = null, remote: Boolean = false) {
    var showHidden by rememberSaveable { mutableStateOf(false) }
            // Where this is, and the way up — above the list, so it is there however far the list is scrolled.
            val up = ServerFs.parent(listing.path)
            val canGoUp = !listing.atRoot && up != null && !busy
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val shape = RoundedCornerShape(8.dp)
                Row(Modifier.clip(shape).background(Palette.surface).alpha(if (canGoUp) 1f else 0.4f).then(if (canGoUp) Modifier.clickable { onOpen(up) } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 6.dp).testTag("files-up"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Glyph.chevronUp, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(12.dp))
                    Text(stringResource(R.string.fs_up), color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                Text(listing.path, color = Palette.secondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f).testTag("files-path"))
                if (busy) CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(14.dp))
            }
            val shown = if (showHidden) listing.entries else listing.entries.filter { !it.isHidden }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                // Why a folder could not be opened, over the one still shown: never an error on an empty page.
                listing.error?.let { code ->
                    item(key = " error") { Group { Text(fsError(code), color = Palette.red, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp).testTag("files-error")) } }
                }
                if (listing.path.isNotEmpty() && !remote) item(key = " handoff") {
                    Group(Modifier.padding(top = if (listing.error == null) 0.dp else 12.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { onHandoff(listing.path) }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("files-handoff"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                            Text(dirAction ?: stringResource(R.string.fs_handoff), color = Palette.accent, fontSize = 15.sp)
                        }
                    }
                    if (dirAction == null) FilesFooter(stringResource(R.string.fs_handoff_footer)) else Box(Modifier.height(12.dp))
                }
                // "Empty" is only said of a folder that was read: while an error is up, no rows just means the reading failed.
                if (shown.isEmpty() && listing.error == null && !busy) item(key = " empty") {
                    Group { Text(stringResource(if (listing.entries.isEmpty()) R.string.fs_empty else R.string.fs_only_hidden), color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp).testTag("files-empty")) }
                }
                items(shown.size, key = { shown[it].name }) { i ->
                    val e = shown[i]
                    val full = listing.path.trimEnd('/') + "/" + e.name
                    val shape = when {
                        shown.size == 1 -> RoundedCornerShape(12.dp)
                        i == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                        i == shown.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(shape).background(Palette.surface)) {
                        if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 44.dp).height(1.dp).background(Palette.hairline))
                        // From another computer a file travels through the phone, and one over the limit is said to be before it is tapped.
                        val tooBig = remote && !e.isDir && e.size > app.pervio.core.chat.RemoteRead.FILE_CAP
                        FileRow(e, tooBig) { if (e.isDir) onOpen(full) else if (!tooBig) onTake(full) }
                    }
                }
                if (listing.truncated) item(key = " capped") { FilesFooter(stringResource(R.string.fs_capped, listing.total)) }
                item(key = " hidden") {
                    Group(Modifier.padding(top = 14.dp)) {
                        Row(Modifier.fillMaxWidth().toggleable(showHidden, role = Role.Switch) { showHidden = it }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("files-hidden"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.fs_show_hidden), color = Palette.primary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Switch(showHidden, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Color.White,
                                uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent))
                        }
                    }
                    // What a tap does on THIS computer (the text, up to 60 KB); from another one a file comes as it is, and the line at the top says so.
                    if (dirAction == null && !remote) FilesFooter(stringResource(R.string.fs_footer))
                }
            }
}

@Composable
private fun Group(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) { content() }

@Composable
private fun FilesFooter(text: String) =
    Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 7.dp, bottom = 10.dp))

@Composable
private fun FileRow(e: ServerFs.Entry, tooBig: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (tooBig) 0.45f else 1f).then(if (tooBig) Modifier else Modifier.clickable(onClick = onClick)).padding(horizontal = 14.dp, vertical = 10.dp)
        .semantics(mergeDescendants = true) { if (tooBig) disabled() }.testTag(if (e.isDir) "files-dir" else "files-file"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (e.isDir) Glyph.folder else Glyph.doc, contentDescription = null, tint = if (e.isDir) Palette.accent else Palette.secondary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(e.name, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            // A link, and where it leads — seen before it is tapped.
            // The mark stands apart from the path: a long path is cut at its head, and a mark typed in front of it went with the cut.
            e.link?.let {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("↳", color = Palette.orange, fontSize = 11.sp)
                    Text(it, color = Palette.orange, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.testTag("files-link"))
                }
            }
        }
        if (tooBig) Text(stringResource(R.string.remote_over_cap), color = Palette.orange, fontSize = 11.sp, maxLines = 1, modifier = Modifier.testTag("files-over-cap"))
        else if (!e.isDir) Text(fileSize(e.size), color = Palette.secondary, fontSize = 11.sp)
        if (e.mtime > 0) Text(relativeTime(e.mtime), color = Palette.secondary, fontSize = 11.sp, maxLines = 1)
        if (e.isDir) Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(11.dp))
    }
}
