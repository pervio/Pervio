package app.pervio.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.Engines
import app.pervio.core.sessions.AgentBackend
import app.pervio.data.ServerProfile

class ServersActions(
    val back: () -> Unit,
    val add: () -> Unit,
    /** A row tapped: this is the computer the app is on from here. */
    val open: (ServerProfile) -> Unit,
    val setHome: (ServerProfile) -> Unit,
    val edit: (ServerProfile) -> Unit,
    /** Forget a computer and what was saved to log in to it. Asked about first. */
    val delete: (ServerProfile) -> Unit,
)

/**
 * "claude ✓ · codex ✗ · cursor ✗ · tmux ✓": what the last connection found there (the iOS row's caption).
 * Antigravity is named only where it is installed: the row is one line of small type, and a fourth "✗" on
 * nearly every computer would push the end of it off the screen.
 */
internal fun Engines.caption(): String =
    (AgentBackend.entries.filter { it != AgentBackend.Antigravity || has(it) }.map { "${it.name.lowercase()} ${if (has(it)) "✓" else "✗"}" } +
        "tmux ${if (tmux.isNotEmpty()) "✓" else "✗"}").joinToString(" · ")

/**
 * The saved computers (the iOS app's ServersListView): every one with its
 * address and what it has, the one the home page leads with marked. A row
 * tapped makes that computer the one in use; held down, it can be made the
 * home one, edited, or deleted — and deleting, which throws away the key or
 * password saved for it, is always asked about first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ServersScreen(computers: List<ServerProfile>, homeId: String?, engines: (String) -> Engines?, on: ServersActions) {
    var deleting by remember { mutableStateOf<ServerProfile?>(null) }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("servers-page")) {
        PageBar(stringResource(R.string.home_servers), "servers-back", on.back) {
            val add = stringResource(R.string.home_add_computer)
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = on.add).semantics { contentDescription = add }.testTag("servers-add"), contentAlignment = Alignment.Center) {
                Icon(Glyph.plus, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
            }
        }
        if (computers.isEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp).testTag("servers-empty"), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Glyph.desktop, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(40.dp))
            Text(stringResource(R.string.servers_none_title), color = Palette.primary, fontSize = 17.sp)
            Text(stringResource(R.string.servers_none_body), color = Palette.secondary, fontSize = 15.sp, lineHeight = 20.sp)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(computers, key = { it.id }) { p ->
                var menu by remember { mutableStateOf(false) }
                val isHome = p.id == homeId
                Box {
                    Column(Modifier.fillMaxWidth().combinedClickable(onClick = { on.open(p) }, onLongClick = { menu = true }).padding(horizontal = 20.dp, vertical = 12.dp)
                        .semantics(mergeDescendants = true) {}.testTag("server-row"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(p.name, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (isHome) Text(stringResource(R.string.servers_home_badge), color = Palette.accent, fontSize = 11.sp, modifier = Modifier.testTag("server-home"))
                        }
                        // An address, never a quantity: the port is written as it is.
                        Text("${p.username}@${p.host}:${p.port}", color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        engines(p.id)?.let { Text(it.caption(), color = Palette.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        // The one already leading the home page is shown and cannot be picked again.
                        DropdownMenuItem(text = { Text(stringResource(R.string.servers_set_home), color = if (isHome) Palette.tertiary else Palette.primary) }, enabled = !isHome,
                            modifier = Modifier.testTag("server-set-home"), leadingIcon = { Icon(Glyph.star, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                            onClick = { menu = false; on.setHome(p) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.servers_edit), color = Palette.primary) }, modifier = Modifier.testTag("server-edit"),
                            leadingIcon = { Icon(Glyph.pencil, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) }, onClick = { menu = false; on.edit(p) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.servers_delete), color = Palette.red) }, modifier = Modifier.testTag("server-delete"),
                            leadingIcon = { Icon(Glyph.trash, contentDescription = null, tint = Palette.red, modifier = Modifier.size(18.dp)) }, onClick = { menu = false; deleting = p })
                    }
                }
                Box(Modifier.fillMaxWidth().padding(start = 20.dp).height(1.dp).background(Palette.hairline))
            }
        }
    }
    deleting?.let { p ->
        AlertDialog(onDismissRequest = { deleting = null }, containerColor = Palette.surface,
            text = { Text(stringResource(R.string.servers_delete_ask), color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.testTag("server-delete-prompt")) },
            confirmButton = { DialogWord(stringResource(R.string.servers_delete), Palette.red, "server-delete-confirm", bold = true) { on.delete(p); deleting = null } },
            dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "server-delete-cancel") { deleting = null } })
    }
}
