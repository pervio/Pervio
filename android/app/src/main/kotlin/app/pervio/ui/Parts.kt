package app.pervio.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pervio.R
import app.pervio.core.sessions.AgentBackend

/** The agent's own mark, as the iOS app shows it beside a conversation and in the title. */
@Composable
fun AgentMark(agent: AgentBackend, size: Dp, modifier: Modifier = Modifier, tint: Color? = null) {
    Image(
        painterResource(
            when (agent) {
                AgentBackend.Claude -> R.drawable.agent_claude
                AgentBackend.Codex -> R.drawable.agent_codex
                AgentBackend.Cursor -> R.drawable.agent_cursor
                AgentBackend.Antigravity -> R.drawable.agent_antigravity
            },
        ),
        contentDescription = null, modifier = modifier.size(size),
        // On a filled chip the mark's own colour may be the fill's: there it is drawn in the chip's ink.
        colorFilter = tint?.let { androidx.compose.ui.graphics.ColorFilter.tint(it) },
    )
}

/**
 * A maker's mark: its own logo when the app carries one (the drawings the iOS
 * app carries, see its VENDOR-LOGOS.md), else a small tinted disc with one or
 * two characters — 智 for 智谱 GLM, DS for DeepSeek, the label's first
 * character for an endpoint of one's own. Shown wherever a third-party
 * provider or another maker's model is in play: beside the model's name at
 * the top of a conversation, on a provider's row in settings. The iOS app's
 * VendorMark, glyph for glyph.
 */
@Composable
fun VendorMark(preset: String?, label: String, size: Dp, modifier: Modifier = Modifier) {
    val logo = vendorLogo(preset)
    if (logo != null) {
        Image(painterResource(logo), contentDescription = label, modifier = modifier.size(size))
    } else {
        val (text, tint) = vendorGlyph(preset, label)
        val fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * if (text.length > 1) 0.42f else 0.58f).toSp() }
        Box(modifier.size(size).clip(CircleShape).background(tint).clearAndSetSemantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            Text(text, color = Color.White, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** The logo the app carries for [preset], if any. Anthropic's and OpenAI's are the marks already carried for Claude Code and Codex. */
fun vendorLogo(preset: String?): Int? = when (preset) {
    "anthropic" -> R.drawable.agent_claude
    "openai" -> R.drawable.agent_codex
    "gemini" -> R.drawable.vendor_gemini
    "grok" -> R.drawable.vendor_grok
    "deepseek" -> R.drawable.vendor_deepseek
    "kimi" -> R.drawable.vendor_kimi
    "qwen" -> R.drawable.vendor_qwen
    "glm" -> R.drawable.vendor_glm
    "minimax" -> R.drawable.vendor_minimax
    "openrouter" -> R.drawable.vendor_openrouter
    else -> null
}

/** What stands in for a logo the app does not carry: (characters, the disc's colour). */
fun vendorGlyph(preset: String?, label: String): Pair<String, Color> = when (preset.orEmpty()) {
    "glm" -> "智" to Color(0.30f, 0.45f, 0.95f)
    "deepseek" -> "DS" to Color(0.25f, 0.55f, 0.95f)
    "kimi" -> "K" to Color(0.15f, 0.65f, 0.60f)
    "minimax" -> "M" to Color(0.95f, 0.45f, 0.20f)
    "qwen" -> "千" to Color(0.55f, 0.35f, 0.90f)
    "openrouter" -> "OR" to Color(0.45f, 0.45f, 0.50f)
    "anthropic" -> "A" to Color(0.85f, 0.47f, 0.34f)
    "openai" -> "O" to Color(0.25f, 0.25f, 0.30f)
    "gemini" -> "G" to Color(0.20f, 0.50f, 0.95f)
    "grok" -> "X" to Color(0.35f, 0.35f, 0.40f)
    else -> (label.trim().firstOrNull()?.uppercase() ?: "?") to Color(0.50f, 0.50f, 0.55f)
}

/** The word the composer addresses: "Message Claude…" (the iOS app's `backend.tag`). */
fun AgentBackend.tag(): String = when (this) {
    AgentBackend.Claude -> "Claude"
    AgentBackend.Codex -> "Codex"
    AgentBackend.Cursor -> "Cursor"
    AgentBackend.Antigravity -> "Antigravity"
}

/** A round key holding one glyph: send, stop. */
@Composable
fun RoundKey(glyph: ImageVector, fill: Color, tint: Color, size: Dp = 30.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
        Icon(glyph, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.6f))
    }
}

/** A word at the foot of a dialog. */
@Composable
internal fun DialogWord(label: String, color: Color, tag: String, bold: Boolean = false, onClick: () -> Unit) {
    Text(label, color = color, fontSize = 16.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(10.dp).testTag(tag))
}

/** Name a conversation. Saved empty, it goes back to being called by its first words. */
@Composable
internal fun RenameDialog(current: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onCancel, containerColor = Palette.surface,
        title = { Text(stringResource(R.string.rename_conversation), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.bg).border(1.dp, Palette.hairline, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (name.isEmpty()) Text(stringResource(R.string.rename_prompt), color = Palette.secondary, fontSize = 14.sp)
                BasicTextField(name, { name = it }, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp),
                    cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth().testTag("rename-field"))
            }
        },
        confirmButton = { DialogWord(stringResource(R.string.save), Palette.accent, "rename-save", bold = true) { onSave(name) } },
        dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "rename-cancel", onClick = onCancel) })
}

/** Deleting asks first: the computer's record of the conversation goes with it. */
@Composable
internal fun DeleteConversationDialog(name: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, containerColor = Palette.surface,
        title = { Text(stringResource(R.string.delete_ask), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(stringResource(R.string.delete_body, name), color = Palette.secondary, fontSize = 13.sp, lineHeight = 19.sp) },
        confirmButton = { DialogWord(stringResource(R.string.delete), Palette.red, "delete-confirm", bold = true, onClick = onDelete) },
        dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "delete-cancel", onClick = onCancel) })
}
