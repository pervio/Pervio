package app.pervio.ui

import app.pervio.ui.DiffLine.Kind.Add
import app.pervio.ui.DiffLine.Kind.Remove
import app.pervio.ui.DiffLine.Kind.Same
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an edit changed is what the person is shown before they trust it: a line marked wrongly is a change misread. */
class LineDiffTest {
    private fun diff(old: String, new: String) = LineDiff.compute(old, new).map { it.kind to it.text }

    @Test fun aChangedLineIsRemovedAndAddedAndTheRestStays() {
        assertEquals(listOf(Same to "fun a() {", Remove to "    val t = 30", Add to "    val t = 60", Same to "}"),
            diff("fun a() {\n    val t = 30\n}", "fun a() {\n    val t = 60\n}"))
    }

    @Test fun linesOnlyAddedOrOnlyRemoved() {
        assertEquals(listOf(Same to "a", Add to "b", Same to "c"), diff("a\nc", "a\nb\nc"))
        assertEquals(listOf(Same to "a", Remove to "b", Same to "c"), diff("a\nb\nc", "a\nc"))
    }

    @Test fun aFileWrittenFromNothingIsAllAdded_andOneEmptiedAllRemoved() {
        assertEquals(listOf(Add to "x", Add to "y"), diff("", "x\ny"))
        assertEquals(listOf(Remove to "x", Remove to "y"), diff("x\ny", ""))
        assertTrue(diff("", "").isEmpty())
    }

    @Test fun indentationAndEmptyLinesAreKeptAsTheyAre() {
        assertEquals(listOf(Same to "  a", Same to "", Remove to "\tb", Add to "    b"), diff("  a\n\n\tb", "  a\n\n    b"))
    }

    @Test fun everyLineOfBothSidesIsShownExactlyOnce() {
        val old = (1..40).joinToString("\n") { if (it % 7 == 0) "old $it" else "line $it" }
        val new = (1..40).joinToString("\n") { if (it % 5 == 0) "new $it" else "line $it" }
        val d = LineDiff.compute(old, new)
        assertEquals(old.split("\n"), d.filter { it.kind != Add }.map { it.text })
        assertEquals(new.split("\n"), d.filter { it.kind != Remove }.map { it.text })
    }

    @Test fun pastSixHundredLinesItIsAllOldThenAllNew() {
        val old = (1..601).joinToString("\n") { "o$it" }
        val d = LineDiff.compute(old, "n1\no2")
        assertEquals(601, d.count { it.kind == Remove })
        assertEquals(listOf(Add to "n1", Add to "o2"), d.takeLast(2).map { it.kind to it.text })
        assertTrue("nothing is called unchanged when it was not worked out", d.none { it.kind == Same })
    }
}
