package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.workflow.ServerTemplate

/**
 * What the home page's Build key reads and does: the computer's workflow
 * templates (null when they could not be read), and the pick — a new workflow
 * (null) or one of those to revise.
 */
class BuildSource(val templates: suspend () -> List<ServerTemplate>?, val pick: (ServerTemplate?) -> Unit)

/**
 * The Build key's sheet (the iOS app's BuildPickerSheet): from scratch, or one
 * of the computer's own templates to revise. A pick only opens a conversation
 * with the builder's chip on its first message — the person reads, types what
 * they want and sends it themselves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BuildPickerSheet(source: BuildSource, onClose: () -> Unit) {
    var templates by remember { mutableStateOf<List<ServerTemplate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val all = source.templates()
        if (all == null) failed = true else templates = all
        loading = false
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("build-picker")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.build_pick_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("build-done"))
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).clickable { source.pick(null) }.padding(horizontal = 14.dp, vertical = 13.dp)
                .semantics(mergeDescendants = true) {}.testTag("build-scratch"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Glyph.plusCircle, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(19.dp))
                Text(stringResource(R.string.build_pick_scratch), color = Palette.accent, fontSize = 16.sp)
            }
            Text(stringResource(R.string.build_pick_existing).uppercase(), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(12.dp)).background(Palette.surface).verticalScroll(rememberScrollState())) {
                if (loading) Row(Modifier.padding(14.dp).testTag("build-loading"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.build_pick_loading), color = Palette.secondary, fontSize = 15.sp)
                } else if (failed) Text(stringResource(R.string.build_pick_error), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp).testTag("build-error"))
                templates.forEachIndexed { i, t ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                    // One that did not parse is shown and cannot be picked.
                    Column(Modifier.fillMaxWidth().alpha(if (t.ok) 1f else 0.4f).then(if (t.ok) Modifier.clickable { source.pick(t) } else Modifier).padding(horizontal = 14.dp, vertical = 10.dp)
                        .semantics(mergeDescendants = true) { if (!t.ok) disabled() }.testTag("build-template"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(t.name.ifEmpty { t.file }, color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!t.summary.isNullOrEmpty()) Text(t.summary!!, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
