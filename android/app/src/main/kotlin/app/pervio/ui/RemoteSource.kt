package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.data.ServerProfile

// What is picked on ANOTHER of the person's computers and carried to the one a
// conversation runs on, through the phone (the iOS app's RemoteTransfer.swift):
// the phone is the only thing that reaches both. The reading itself is in
// core (RemoteRead); here are the page's parts.

/**
 * What the strip above the message field is doing for a pick from another
 * computer: connecting, then reading, then delivering — and the percentage
 * belongs to the stage shown (it starts over with each).
 */
sealed interface TransferStage {
    /** Dialing the other computer. */
    data class Connecting(val name: String) : TransferStage
    /** Asking the other computer for something that arrives in one piece: nothing to count yet. */
    data class Asking(val name: String) : TransferStage
    /** The other computer → phone, piece by piece. */
    data class Reading(val name: String) : TransferStage
    /** Phone → this computer. */
    data class Delivering(val name: String) : TransferStage
}

@Composable
internal fun TransferStage.label(percent: Int): String = when (this) {
    is TransferStage.Connecting -> stringResource(R.string.transfer_connecting, name)
    is TransferStage.Asking -> stringResource(R.string.transfer_asking, name)
    is TransferStage.Reading -> stringResource(R.string.transfer_reading, name, percent)
    is TransferStage.Delivering -> stringResource(R.string.transfer_delivering, name, percent)
}

/**
 * A picked name turned out to be a link to a file outside the folder it was
 * picked in: the person is told where it leads and asked before a byte of it
 * is read. A repository can carry a `notes.txt` that is a link to a private key.
 */
data class LinkQuestion(val name: String, val real: String, val computer: String)

/** A computer's name on the strip and in what is written — with its address when the two computers carry the same name. */
internal fun transferName(p: ServerProfile, beside: ServerProfile): String = if (p.name == beside.name) "${p.name} · ${p.host}" else p.name

/**
 * "From [name ⌄]": whose files or conversations the page lists — the
 * conversation's own computer, or another saved one — and, for another one,
 * the line saying how a pick gets here. [selected]: the other computer's id;
 * null is this one.
 */
@Composable
internal fun SourceSwitcher(here: ServerProfile, others: List<ServerProfile>, selected: String?, note: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // Two entries of one name are told apart by their address.
    fun title(p: ServerProfile) = if ((others + here).count { it.name == p.name } > 1) "${p.name} · ${p.host}" else p.name
    val shown = others.firstOrNull { it.id == selected } ?: here
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.source_label), color = Palette.secondary, fontSize = 13.sp)
            Box {
                Row(Modifier.clip(CircleShape).background(Palette.surface).border(1.dp, Palette.hairline, CircleShape).clickable { open = true }.padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics(mergeDescendants = true) {}.testTag("source-switcher"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Glyph.desktop, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(13.dp))
                    Text(title(shown), color = Palette.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 220.dp))
                    Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(10.dp))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.source_here, title(here)), color = Palette.primary, fontSize = 14.sp) }, modifier = Modifier.testTag("source-here"),
                        trailingIcon = { if (selected == null) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp)) }, onClick = { open = false; onSelect(null) })
                    for (p in others) DropdownMenuItem(text = { Text(title(p), color = Palette.primary, fontSize = 14.sp) }, modifier = Modifier.testTag("source-other"),
                        trailingIcon = { if (selected == p.id) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp)) }, onClick = { open = false; onSelect(p.id) })
                }
            }
        }
        if (note != null) Text(note, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("source-note"))
    }
}

/** The question about a link, and its two keys. Put aside, it is answered no. */
@Composable
internal fun LinkQuestionDialog(q: LinkQuestion, onAnswer: (Boolean) -> Unit) {
    AlertDialog(onDismissRequest = { onAnswer(false) }, containerColor = Palette.surface,
        title = { Text(stringResource(R.string.remote_link_title, q.name), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("link-title")) },
        text = { Text(stringResource(R.string.remote_link_body, q.real, q.computer), color = Palette.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("link-body")) },
        confirmButton = { DialogWord(stringResource(R.string.remote_link_bring), Palette.accent, "link-bring", bold = true) { onAnswer(true) } },
        dismissButton = { DialogWord(stringResource(R.string.remote_link_skip), Palette.accent, "link-skip") { onAnswer(false) } })
}
