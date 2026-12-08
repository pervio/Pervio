package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.provision.ConnectDoctor
import app.pervio.core.provision.ConnectDoctor.Finding
import app.pervio.core.provision.ConnectDoctor.Verdict

/** A check-up under way or done: the checks so far, and whether more are coming. */
data class DoctorUi(val checks: List<ConnectDoctor.Check> = emptyList(), val running: Boolean = false)

@Composable
private fun title(id: String): String = stringResource(when (id) {
    "ssh" -> R.string.doctor_ssh_title
    "claude" -> R.string.doctor_claude_title
    "codex" -> R.string.doctor_codex_title
    "cursor" -> R.string.doctor_cursor_title
    "antigravity" -> R.string.doctor_antigravity_title
    "creds" -> R.string.doctor_creds_title
    "python" -> R.string.doctor_python_title
    else -> R.string.doctor_scripts_title
})

/** What a check found, in words: for a pass that found something, where it found it. */
@Composable
private fun detail(c: ConnectDoctor.Check): String = when (c.finding) {
    Finding.SshPass -> stringResource(R.string.doctor_ssh_pass)
    Finding.SshRefused -> stringResource(R.string.doctor_ssh_refused)
    Finding.SshTimeout -> stringResource(R.string.doctor_ssh_timeout)
    Finding.SshAuth -> stringResource(R.string.doctor_ssh_auth)
    // Not one of the usual reasons: what was said, as it was said, and what to look at first.
    Finding.SshOther -> c.text + "\n" + stringResource(R.string.doctor_ssh_generic)
    Finding.ExecFailed -> stringResource(R.string.doctor_exec_failed)
    Finding.ClaudeFound, Finding.CodexFound, Finding.CursorFound, Finding.AntigravityFound, Finding.PythonFound -> c.text
    Finding.ClaudeMissing -> stringResource(R.string.doctor_claude_missing)
    Finding.CodexMissing -> stringResource(R.string.doctor_codex_missing)
    Finding.CursorMissing -> stringResource(R.string.doctor_cursor_missing)
    Finding.AntigravityMissing -> stringResource(R.string.doctor_antigravity_missing)
    Finding.AgentAbsent -> stringResource(R.string.doctor_agent_absent)
    Finding.CredsOptional -> stringResource(R.string.doctor_creds_optional)
    Finding.CredsPass -> stringResource(R.string.doctor_creds_pass)
    Finding.CredsMissing -> stringResource(R.string.doctor_creds_missing)
    Finding.PythonMissing -> stringResource(R.string.doctor_python_missing)
    Finding.ScriptsWillPave -> stringResource(R.string.doctor_scripts_will_pave)
    Finding.Skipped -> stringResource(R.string.doctor_skipped)
}

/**
 * "Connection checkup": one row for each thing looked at, a mark for how it
 * went, and under a failing one how to fix it. The iOS app's ConnectDoctorView.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DoctorSheet(ui: DoctorUi, onRerun: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("doctor-sheet")) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.doctor_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.doctor_rerun), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).alpha(if (ui.running) 0.4f else 1f).clip(RoundedCornerShape(8.dp))
                        .then(if (ui.running) Modifier else Modifier.clickable(onClick = onRerun)).padding(8.dp).testTag("doctor-rerun"))
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("doctor-done"))
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                if (ui.running && ui.checks.isEmpty()) item { Waiting(stringResource(R.string.doctor_running)) }
                card(ui.checks, key = { it.id }) { c ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).semantics(mergeDescendants = true) {}.testTag("doctor-check"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (c.verdict) {
                                Verdict.Pass -> Mark(Glyph.check, Palette.green, "doctor-pass")
                                Verdict.Fail -> Mark(Glyph.xSmall, Palette.red, "doctor-fail")
                                Verdict.Skipped -> Box(Modifier.size(18.dp).testTag("doctor-skipped"), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(9.dp, 1.6.dp).background(Palette.secondary))
                                }
                                // Missing and not a problem (another agent is there): an empty ring, as the iOS page's `circle`.
                                Verdict.Note -> Box(Modifier.size(18.dp).border(1.5.dp, Palette.secondary, CircleShape).testTag("doctor-note"))
                            }
                            Text(title(c.id), color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        // What to do is read in full, and can be copied: a command to type on the computer is among it.
                        SelectionContainer {
                            Text(detail(c), color = if (c.verdict == Verdict.Fail) Palette.primary else Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Mark(glyph: androidx.compose.ui.graphics.vector.ImageVector, color: Color, tag: String) =
    Box(Modifier.size(18.dp).clip(CircleShape).background(color).testTag(tag), contentAlignment = Alignment.Center) {
        Icon(glyph, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
    }
