package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One line of an edit as it is shown: left as it was, added, or removed. */
data class DiffLine(val kind: Kind, val text: String) {
    enum class Kind { Same, Add, Remove }
}

/**
 * What an edit changed, line by line — the iOS app's own reckoning
 * (DiffView.swift, computeLineDiff): the longest run of lines the two sides
 * share stays, what is only in the old side is removed, what is only in the
 * new is added. Past 600 lines a side, working that out costs more than it is
 * worth: everything old is shown removed and everything new added.
 */
object LineDiff {
    private const val CAP = 600

    fun compute(old: String, new: String): List<DiffLine> {
        val a = if (old.isEmpty()) emptyList() else old.split("\n")
        val b = if (new.isEmpty()) emptyList() else new.split("\n")
        if (a.size > CAP || b.size > CAP) return a.map { DiffLine(DiffLine.Kind.Remove, it) } + b.map { DiffLine(DiffLine.Kind.Add, it) }
        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = ArrayList<DiffLine>(n + m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { out += DiffLine(DiffLine.Kind.Same, a[i]); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { out += DiffLine(DiffLine.Kind.Remove, a[i]); i++ }
                else -> { out += DiffLine(DiffLine.Kind.Add, b[j]); j++ }
            }
        }
        while (i < n) out += DiffLine(DiffLine.Kind.Remove, a[i++])
        while (j < m) out += DiffLine(DiffLine.Kind.Add, b[j++])
        return out
    }
}

/**
 * An edit's two sides as one column of lines: a removed line on red with a
 * minus before it, an added one on green with a plus, the rest as they are.
 * Long lines wrap to the page rather than run off its side.
 */
@Composable
fun DiffView(old: String, new: String, modifier: Modifier = Modifier) {
    val lines = remember(old, new) { LineDiff.compute(old, new) }
    Column(modifier.fillMaxWidth().testTag("diff")) {
        for (line in lines) {
            val (sign, signColor, ground, tag) = when (line.kind) {
                DiffLine.Kind.Add -> Look("+", Color(0xFF8CD98C), Palette.green.copy(alpha = 0.16f), "diff-add")
                DiffLine.Kind.Remove -> Look("-", Color(0xFFF28C8C), Palette.red.copy(alpha = 0.16f), "diff-remove")
                DiffLine.Kind.Same -> Look(" ", Color(0xFF808080), Color.Transparent, "diff-same")
            }
            Row(Modifier.fillMaxWidth().background(ground).padding(horizontal = 6.dp, vertical = 1.dp).semantics(mergeDescendants = true) {}.testTag(tag)) {
                Text(sign, color = signColor, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.width(13.dp))
                Text(line.text.ifEmpty { " " }, color = Color(0xFFE0E0E0), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

private data class Look(val sign: String, val signColor: Color, val ground: Color, val tag: String)
