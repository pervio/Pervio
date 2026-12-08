package app.pervio.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The small line drawings the pages use, in the places the iOS app uses a
 * system symbol. Drawn here (a 24-unit square, round-ended 1.8 strokes) rather
 * than taken from an icon library: there are two dozen of them, and Apple's
 * own symbols are not ours to ship. Each is tinted where it is used.
 */
object Glyph {
    private fun line(name: String, width: Float = 1.8f, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw,
        ).build()

    private fun solid(name: String, evenOdd: Boolean = false, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            fill = SolidColor(Color.Black), pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero, pathBuilder = draw,
        ).build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y)
        horizontalLineToRelative(w - 2 * r); arcToRelative(r, r, 0f, false, true, r, r)
        verticalLineToRelative(h - 2 * r); arcToRelative(r, r, 0f, false, true, -r, r)
        horizontalLineToRelative(-(w - 2 * r)); arcToRelative(r, r, 0f, false, true, -r, -r)
        verticalLineToRelative(-(h - 2 * r)); arcToRelative(r, r, 0f, false, true, r, -r)
        close()
    }

    val chevronLeft = line("chevronLeft", 2.2f) { moveTo(15f, 4.5f); lineTo(7.5f, 12f); lineTo(15f, 19.5f) }
    val chevronRight = line("chevronRight", 2.2f) { moveTo(9f, 4.5f); lineTo(16.5f, 12f); lineTo(9f, 19.5f) }
    val chevronDown = line("chevronDown", 2.2f) { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }
    val chevronUp = line("chevronUp", 2.2f) { moveTo(5f, 15f); lineTo(12f, 8f); lineTo(19f, 15f) }
    val check = line("check", 2.2f) { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19.5f, 7f) }

    /** A new conversation: a sheet with a pencil at its corner. */
    val compose = line("compose") {
        moveTo(11.5f, 4.5f); horizontalLineTo(7f); arcToRelative(2.5f, 2.5f, 0f, false, false, -2.5f, 2.5f)
        verticalLineTo(17f); arcToRelative(2.5f, 2.5f, 0f, false, false, 2.5f, 2.5f)
        horizontalLineTo(17f); arcToRelative(2.5f, 2.5f, 0f, false, false, 2.5f, -2.5f); verticalLineTo(12.5f)
        moveTo(18.3f, 3.2f); lineTo(20.8f, 5.7f); lineTo(12.3f, 14.2f); lineTo(9.3f, 14.7f); lineTo(9.8f, 11.7f); close()
    }

    val magnifier = line("magnifier") { circle(10.5f, 10.5f, 6f); moveTo(15f, 15f); lineTo(20f, 20f) }

    private fun PathBuilder.sheet() {
        moveTo(7.5f, 3f); horizontalLineTo(14f); lineTo(18.5f, 7.5f); verticalLineTo(19.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f); horizontalLineTo(7f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f); verticalLineTo(4.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); close()
    }
    val doc = line("doc") { sheet(); moveTo(9f, 12f); horizontalLineTo(15f); moveTo(9f, 16f); horizontalLineTo(15f) }
    val docPlus = line("docPlus") { sheet(); moveTo(12f, 11f); verticalLineTo(17f); moveTo(9f, 14f); horizontalLineTo(15f) }
    val pencil = line("pencil") { moveTo(4.5f, 19.5f); lineTo(5.5f, 15.5f); lineTo(16.5f, 4.5f); lineTo(19.5f, 7.5f); lineTo(8.5f, 18.5f); close() }
    val terminal = line("terminal") {
        roundRect(3f, 5f, 18f, 14f, 2.5f)
        moveTo(7f, 9.5f); lineTo(10f, 12f); lineTo(7f, 14.5f); moveTo(12.5f, 14.5f); horizontalLineTo(16.5f)
    }
    val globe = line("globe") {
        circle(12f, 12f, 8.5f); moveTo(3.5f, 12f); horizontalLineTo(20.5f)
        moveTo(12f, 3.5f); arcToRelative(13f, 13f, 0f, false, true, 0f, 17f); moveTo(12f, 3.5f); arcToRelative(13f, 13f, 0f, false, false, 0f, 17f)
    }
    val sparkles = solid("sparkles") {
        moveTo(10f, 4f); lineTo(11.8f, 9.2f); lineTo(17f, 11f); lineTo(11.8f, 12.8f); lineTo(10f, 18f); lineTo(8.2f, 12.8f); lineTo(3f, 11f); lineTo(8.2f, 9.2f); close()
        moveTo(18f, 3f); lineTo(18.8f, 5.2f); lineTo(21f, 6f); lineTo(18.8f, 6.8f); lineTo(18f, 9f); lineTo(17.2f, 6.8f); lineTo(15f, 6f); lineTo(17.2f, 5.2f); close()
        moveTo(18f, 15f); lineTo(18.8f, 17.2f); lineTo(21f, 18f); lineTo(18.8f, 18.8f); lineTo(18f, 21f); lineTo(17.2f, 18.8f); lineTo(15f, 18f); lineTo(17.2f, 17.2f); close()
    }
    val checklist = line("checklist") {
        moveTo(4f, 7f); lineTo(5.5f, 8.5f); lineTo(8f, 5.5f); moveTo(11f, 7f); horizontalLineTo(20f)
        moveTo(4f, 13f); lineTo(5.5f, 14.5f); lineTo(8f, 11.5f); moveTo(11f, 13f); horizontalLineTo(20f)
        moveTo(4.5f, 18.5f); horizontalLineTo(7.5f); moveTo(11f, 18.5f); horizontalLineTo(20f)
    }
    val branch = line("branch") {
        circle(6.5f, 6f, 2f); circle(6.5f, 18f, 2f); circle(17.5f, 8f, 2f)
        moveTo(6.5f, 8f); verticalLineTo(16f); moveTo(17.5f, 10f); arcToRelative(6f, 6f, 0f, false, true, -6f, 4.5f); horizontalLineTo(6.5f)
    }
    val wrench = line("wrench") {
        moveTo(14.5f, 6.5f); arcToRelative(4f, 4f, 0f, false, false, 5f, 5f); lineTo(21f, 13f)
        moveTo(14.5f, 6.5f); lineTo(17f, 4f); arcToRelative(5f, 5f, 0f, false, false, -6.6f, 6.2f); lineTo(4f, 16.6f)
        arcToRelative(1.9f, 1.9f, 0f, false, false, 2.7f, 2.7f); lineTo(13.1f, 12.9f); arcToRelative(5f, 5f, 0f, false, false, 6.4f, -1.4f)
    }

    /** Thinking: two lobes and the fold between them. */
    val brain = line("brain", 1.6f) {
        moveTo(12f, 5.5f); arcToRelative(3f, 3f, 0f, false, false, -5.6f, -0.6f); arcToRelative(3.2f, 3.2f, 0f, false, false, -2.6f, 4.6f)
        arcToRelative(3.4f, 3.4f, 0f, false, false, 0.3f, 5.6f); arcToRelative(3.3f, 3.3f, 0f, false, false, 4.4f, 3.6f)
        arcToRelative(2.6f, 2.6f, 0f, false, false, 3.5f, -1.2f); verticalLineTo(5.5f)
        moveTo(12f, 5.5f); arcToRelative(3f, 3f, 0f, false, true, 5.6f, -0.6f); arcToRelative(3.2f, 3.2f, 0f, false, true, 2.6f, 4.6f)
        arcToRelative(3.4f, 3.4f, 0f, false, true, -0.3f, 5.6f); arcToRelative(3.3f, 3.3f, 0f, false, true, -4.4f, 3.6f)
        arcToRelative(2.6f, 2.6f, 0f, false, true, -3.5f, -1.2f)
        moveTo(8f, 10.5f); arcToRelative(2.2f, 2.2f, 0f, false, false, 4f, 0.8f); moveTo(16f, 13.5f); arcToRelative(2.2f, 2.2f, 0f, false, false, -4f, -0.8f)
    }

    /** Chat mode: a speech bubble, filled. */
    val bubble = solid("bubble") {
        moveTo(6f, 4f); horizontalLineTo(18f); arcToRelative(3f, 3f, 0f, false, true, 3f, 3f); verticalLineTo(13f)
        arcToRelative(3f, 3f, 0f, false, true, -3f, 3f); horizontalLineTo(10.5f); lineTo(6f, 20f); verticalLineTo(16f)
        arcToRelative(3f, 3f, 0f, false, true, -3f, -3f); verticalLineTo(7f); arcToRelative(3f, 3f, 0f, false, true, 3f, -3f); close()
    }

    /** Run mode: it goes on overnight — a crescent and a star. */
    val moon = solid("moon") {
        moveTo(13.5f, 4f); arcToRelative(8.2f, 8.2f, 0f, true, false, 6.5f, 11.2f)
        arcToRelative(6.6f, 6.6f, 0f, false, true, -6.5f, -11.2f); close()
        moveTo(18f, 3.5f); lineTo(18.7f, 5.3f); lineTo(20.5f, 6f); lineTo(18.7f, 6.7f); lineTo(18f, 8.5f); lineTo(17.3f, 6.7f); lineTo(15.5f, 6f); lineTo(17.3f, 5.3f); close()
    }

    val arrowUp = line("arrowUp", 2.4f) { moveTo(12f, 18.5f); verticalLineTo(6f); moveTo(6.5f, 11f); lineTo(12f, 5.5f); lineTo(17.5f, 11f) }
    val arrowUpCircle = line("arrowUpCircle", 1.6f) {
        circle(12f, 12f, 9f); moveTo(12f, 16.5f); verticalLineTo(8f); moveTo(8.5f, 11.2f); lineTo(12f, 7.7f); lineTo(15.5f, 11.2f)
    }
    val stop = solid("stop") { roundRect(7.5f, 7.5f, 9f, 9f, 2f) }
    val shield = line("shield") {
        moveTo(12f, 3.5f); lineTo(19f, 6.5f); verticalLineTo(11.5f); arcToRelative(8.5f, 8.5f, 0f, false, true, -7f, 9f)
        arcToRelative(8.5f, 8.5f, 0f, false, true, -7f, -9f); verticalLineTo(6.5f); close()
    }

    /** The list of conversations: a page with its side column marked off. */
    val sidebar = line("sidebar") { roundRect(3f, 5f, 18f, 14f, 2.5f); moveTo(9.5f, 5f); verticalLineTo(19f); moveTo(5.5f, 9f); horizontalLineTo(7.2f); moveTo(5.5f, 12f); horizontalLineTo(7.2f) }
    val trash = line("trash") {
        moveTo(4.5f, 7f); horizontalLineTo(19.5f); moveTo(9.5f, 7f); verticalLineTo(4.5f); horizontalLineTo(14.5f); verticalLineTo(7f)
        moveTo(6.5f, 7f); lineTo(7.3f, 19f); arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, 1.4f); horizontalLineTo(15.2f)
        arcToRelative(1.5f, 1.5f, 0f, false, false, 1.5f, -1.4f); lineTo(17.5f, 7f); moveTo(10.2f, 11f); verticalLineTo(16.5f); moveTo(13.8f, 11f); verticalLineTo(16.5f)
    }
    val pin = solid("pin") {
        moveTo(8f, 3f); horizontalLineTo(16f); verticalLineTo(5f); lineTo(14.5f, 6f); verticalLineTo(11f); lineTo(17.5f, 14f); verticalLineTo(15.5f)
        horizontalLineTo(13f); verticalLineTo(21f); lineTo(12f, 22.5f); lineTo(11f, 21f); verticalLineTo(15.5f); horizontalLineTo(6.5f); verticalLineTo(14f); lineTo(9.5f, 11f); verticalLineTo(6f); lineTo(8f, 5f); close()
    }
    val bubbles = line("bubbles", 1.6f) {
        moveTo(5f, 4.5f); horizontalLineTo(13f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(10.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
        horizontalLineTo(8f); lineTo(5f, 15f); verticalLineTo(12.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); verticalLineTo(6.5f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close()
        moveTo(17.5f, 9.5f); horizontalLineTo(19f); arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(15.5f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
        verticalLineTo(20f); lineTo(16f, 17.5f); horizontalLineTo(11f); arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
    }
    val xCircle = solid("xCircle", evenOdd = true) {
        circle(12f, 12f, 9f)
        moveTo(8.9f, 7.8f); lineTo(12f, 10.9f); lineTo(15.1f, 7.8f); lineTo(16.2f, 8.9f); lineTo(13.1f, 12f); lineTo(16.2f, 15.1f); lineTo(15.1f, 16.2f)
        lineTo(12f, 13.1f); lineTo(8.9f, 16.2f); lineTo(7.8f, 15.1f); lineTo(10.9f, 12f); lineTo(7.8f, 8.9f); close()
    }
    val folder = line("folder") {
        moveTo(3.5f, 7f); arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); horizontalLineTo(9.5f); lineTo(11.5f, 7.5f); horizontalLineTo(18.5f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(17f); arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); horizontalLineTo(5.5f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); close()
    }
    val arrowUpRight = line("arrowUpRight", 2f) { moveTo(7f, 17f); lineTo(17f, 7f); moveTo(9f, 7f); horizontalLineTo(17f); verticalLineTo(15f) }
    val plus = line("plus", 2f) { moveTo(12f, 5f); verticalLineTo(19f); moveTo(5f, 12f); horizontalLineTo(19f) }
    val photo = line("photo") {
        roundRect(3.5f, 5f, 17f, 14f, 2.5f); circle(9f, 10f, 1.6f)
        moveTo(4f, 17f); lineTo(9.5f, 12.5f); lineTo(13f, 15.5f); lineTo(16f, 13f); lineTo(20f, 16.5f)
    }
    val xSmall = line("xSmall", 2f) { moveTo(7f, 7f); lineTo(17f, 17f); moveTo(17f, 7f); lineTo(7f, 17f) }
    /** Round again: most of a circle, and the arrowhead it ends in. */
    val reload = line("reload", 2f) {
        moveTo(19f, 12f); arcToRelative(7f, 7f, 0f, true, true, -2.05f, -4.95f)
        moveTo(19.5f, 4.5f); lineTo(19.5f, 8.5f); lineTo(15.5f, 8.5f)
    }
    /** A camera: its body, the bump its finder sits in, and the lens. */
    val camera = line("camera") {
        moveTo(8.2f, 7f); lineTo(9.6f, 4.8f); horizontalLineTo(14.4f); lineTo(15.8f, 7f)
        roundRect(3.5f, 7f, 17f, 12.5f, 2.5f); circle(12f, 13.2f, 3.3f)
    }
    val gear = line("gear") {
        circle(12f, 12f, 3f)
        moveTo(12f, 3f); verticalLineTo(5.5f); moveTo(12f, 18.5f); verticalLineTo(21f); moveTo(3f, 12f); horizontalLineTo(5.5f); moveTo(18.5f, 12f); horizontalLineTo(21f)
        moveTo(5.6f, 5.6f); lineTo(7.4f, 7.4f); moveTo(16.6f, 16.6f); lineTo(18.4f, 18.4f); moveTo(5.6f, 18.4f); lineTo(7.4f, 16.6f); moveTo(16.6f, 7.4f); lineTo(18.4f, 5.6f)
    }
    val stopCircle = line("stopCircle", 1.6f) { circle(12f, 12f, 9f); roundRect(9f, 9f, 6f, 6f, 1f) }
    val play = solid("play") { moveTo(7f, 4.5f); lineTo(19f, 12f); lineTo(7f, 19.5f); close() }
    val sliders = line("sliders") {
        moveTo(4f, 7f); horizontalLineTo(20f); moveTo(4f, 12f); horizontalLineTo(20f); moveTo(4f, 17f); horizontalLineTo(20f)
        circle(9f, 7f, 2f); circle(15f, 12f, 2f); circle(8f, 17f, 2f)
    }
    val bolt = solid("bolt") { moveTo(13.5f, 2.5f); lineTo(5f, 13.5f); horizontalLineTo(11f); lineTo(10f, 21.5f); lineTo(19f, 10f); horizontalLineTo(13f); close() }
    val hand = line("hand") {
        moveTo(8f, 12f); verticalLineTo(5.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 3f, 0f); verticalLineTo(11f)
        moveTo(11f, 11f); verticalLineTo(4.5f); arcToRelative(1.5f, 1.5f, 0f, false, true, 3f, 0f); verticalLineTo(11f)
        moveTo(14f, 11f); verticalLineTo(6f); arcToRelative(1.5f, 1.5f, 0f, false, true, 3f, 0f); verticalLineTo(14f)
        arcToRelative(7f, 7f, 0f, false, true, -7f, 7f); arcToRelative(6f, 6f, 0f, false, true, -5.2f, -3f); lineTo(3.2f, 13.6f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 2.5f, -1.6f); lineTo(8f, 14.5f)
    }
    val code = line("code") { moveTo(8.5f, 7f); lineTo(3.5f, 12f); lineTo(8.5f, 17f); moveTo(15.5f, 7f); lineTo(20.5f, 12f); lineTo(15.5f, 17f); moveTo(13.5f, 5f); lineTo(10.5f, 19f) }
    val clipboard = line("clipboard") {
        roundRect(5f, 4.5f, 14f, 16.5f, 2f); roundRect(9f, 3f, 6f, 3.5f, 1.2f)
        moveTo(8.5f, 11f); horizontalLineTo(9f); moveTo(11.5f, 11f); horizontalLineTo(15.5f); moveTo(8.5f, 15f); horizontalLineTo(9f); moveTo(11.5f, 15f); horizontalLineTo(15.5f)
    }
    val warning = solid("warning", evenOdd = true) {
        moveTo(12f, 3f); lineTo(22f, 20.5f); horizontalLineTo(2f); close()
        moveTo(11f, 9.5f); horizontalLineTo(13f); verticalLineTo(15f); horizontalLineTo(11f); close()
        moveTo(11f, 16.5f); horizontalLineTo(13f); verticalLineTo(18.5f); horizontalLineTo(11f); close()
    }
    val lock = solid("lock", evenOdd = true) {
        roundRect(5f, 10.5f, 14f, 10.5f, 2f)
        moveTo(8f, 10.5f); verticalLineTo(8f); arcToRelative(4f, 4f, 0f, false, true, 8f, 0f); verticalLineTo(10.5f)
        horizontalLineTo(14f); verticalLineTo(8f); arcToRelative(2f, 2f, 0f, false, false, -4f, 0f); verticalLineTo(10.5f); close()
    }

    /** Two people: a group, or a message to all of it. */
    val people = solid("people") {
        circle(9f, 8f, 3.4f)
        moveTo(2.5f, 19.5f); arcToRelative(6.5f, 6.5f, 0f, false, true, 13f, 0f); close()
        circle(17.2f, 8.8f, 2.7f)
        moveTo(17.2f, 13.2f); arcToRelative(5.2f, 5.2f, 0f, false, true, 4.8f, 6.3f); horizontalLineTo(17.4f); arcToRelative(8.4f, 8.4f, 0f, false, false, -2.6f, -5.6f)
        arcToRelative(5f, 5f, 0f, false, true, 2.4f, -0.7f); close()
    }
    /** One person: a word to one member. */
    val person = solid("person") {
        circle(12f, 8f, 3.6f)
        moveTo(5f, 20f); arcToRelative(7f, 7f, 0f, false, true, 14f, 0f); close()
    }
    val star = line("star", 1.6f) {
        moveTo(12f, 3.5f); lineTo(14.6f, 9f); lineTo(20.5f, 9.7f); lineTo(16.1f, 13.8f); lineTo(17.3f, 19.7f); lineTo(12f, 16.7f)
        lineTo(6.7f, 19.7f); lineTo(7.9f, 13.8f); lineTo(3.5f, 9.7f); lineTo(9.4f, 9f); close()
    }
    /** More: three dots in a ring. */
    val ellipsisCircle = line("ellipsisCircle", 1.6f) {
        circle(12f, 12f, 9f)
        moveTo(8f, 12f); horizontalLineToRelative(0.01f); moveTo(12f, 12f); horizontalLineToRelative(0.01f); moveTo(16f, 12f); horizontalLineToRelative(0.01f)
    }
    val checkCircle = solid("checkCircle", evenOdd = true) {
        circle(12f, 12f, 9f)
        moveTo(7.6f, 12.4f); lineTo(8.9f, 11.1f); lineTo(11f, 13.2f); lineTo(15.3f, 8.5f); lineTo(16.7f, 9.7f); lineTo(11.1f, 15.9f); close()
    }
    val minusCircle = solid("minusCircle", evenOdd = true) {
        circle(12f, 12f, 9f)
        moveTo(7.5f, 11.1f); horizontalLineTo(16.5f); verticalLineTo(12.9f); horizontalLineTo(7.5f); close()
    }
    val questionCircle = line("questionCircle", 1.7f) {
        circle(12f, 12f, 9f)
        moveTo(9.4f, 9.6f); arcToRelative(2.7f, 2.7f, 0f, true, true, 4f, 2.4f); arcToRelative(2f, 2f, 0f, false, false, -1.4f, 1.9f)
        moveTo(12f, 16.6f); horizontalLineToRelative(0.01f)
    }
    /** A ring of dots: asked, and no answer yet. */
    val dottedCircle = line("dottedCircle", 2f) {
        for (i in 0 until 8) {
            val a = Math.PI * 2 * i / 8
            moveTo(12f + 8f * kotlin.math.cos(a).toFloat(), 12f + 8f * kotlin.math.sin(a).toFloat()); horizontalLineToRelative(0.01f)
        }
    }
    /** Two panes, one above the other. */
    val splitRows = line("splitRows") { roundRect(4.5f, 3.5f, 15f, 17f, 2.5f); moveTo(4.5f, 12f); horizontalLineTo(19.5f) }
    /** One pane. */
    val onePane = line("onePane") { roundRect(6f, 3.5f, 12f, 17f, 2.5f) }
    /** Lines of text, ticked: a round's conclusion. */
    val textCheck = line("textCheck") {
        moveTo(4f, 6.5f); horizontalLineTo(15f); moveTo(4f, 11.5f); horizontalLineTo(11f); moveTo(4f, 16.5f); horizontalLineTo(9f)
        moveTo(13f, 16f); lineTo(15.5f, 18.5f); lineTo(20f, 12.5f)
    }
    /** A bubble with lines in it: say what you make of this. */
    val textBubble = line("textBubble", 1.6f) {
        moveTo(6f, 4.5f); horizontalLineTo(18f); arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, 2.5f); verticalLineTo(14f); arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, 2.5f)
        horizontalLineTo(11f); lineTo(7f, 20f); verticalLineTo(16.5f); horizontalLineTo(6f); arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, -2.5f); verticalLineTo(7f)
        arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, -2.5f); close()
        moveTo(8f, 9f); horizontalLineTo(16f); moveTo(8f, 12.5f); horizontalLineTo(13f)
    }

    /** A page of a calendar with a clock's hands: something set for a time of day. */
    val calendarClock = line("calendarClock") {
        roundRect(3.5f, 5f, 17f, 15.5f, 2.5f); moveTo(3.5f, 9.5f); horizontalLineTo(20.5f); moveTo(8f, 3f); verticalLineTo(6.5f); moveTo(16f, 3f); verticalLineTo(6.5f)
        moveTo(12f, 12.5f); verticalLineTo(15.5f); lineTo(14.5f, 16.8f)
    }
    val thumbUp = line("thumbUp") {
        moveTo(8f, 10.5f); lineTo(11.5f, 3.5f); arcToRelative(2.2f, 2.2f, 0f, false, true, 2.3f, 2.6f); lineTo(13.2f, 9.5f); horizontalLineTo(18f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, 2.4f); lineTo(18.8f, 18.3f); arcToRelative(2f, 2f, 0f, false, true, -2f, 1.7f); horizontalLineTo(8f); close()
        moveTo(8f, 10.5f); horizontalLineTo(4.5f); verticalLineTo(20f); horizontalLineTo(8f)
    }
    val playCircle = line("playCircle", 1.6f) { circle(12f, 12f, 9f); moveTo(10f, 8.3f); lineTo(16f, 12f); lineTo(10f, 15.7f); close() }

    /** A screen on its stand: the computer itself. */
    val desktop = line("desktop") {
        roundRect(3f, 4.5f, 18f, 12f, 2f); moveTo(9f, 20f); horizontalLineTo(15f); moveTo(12f, 16.5f); verticalLineTo(20f)
    }
    /** Four tiles: a shelf to look along. */
    val grid = solid("grid") { roundRect(4f, 4f, 7f, 7f, 1.5f); roundRect(13f, 4f, 7f, 7f, 1.5f); roundRect(4f, 13f, 7f, 7f, 1.5f); roundRect(13f, 13f, 7f, 7f, 1.5f) }

    /** The sun coming up over a line: something delivered every morning. */
    val sunrise = line("sunrise") {
        moveTo(3f, 18f); horizontalLineTo(21f); moveTo(7f, 18f); arcToRelative(5f, 5f, 0f, false, true, 10f, 0f)
        moveTo(12f, 5f); verticalLineTo(8f); moveTo(4.6f, 10.6f); lineTo(6.6f, 12.4f); moveTo(19.4f, 10.6f); lineTo(17.4f, 12.4f); moveTo(8f, 21f); horizontalLineTo(16f)
    }
    /** A wand with its sparks: something done on request. */
    val wand = line("wand") {
        moveTo(4f, 20f); lineTo(14.5f, 9.5f); moveTo(13f, 8f); lineTo(16f, 11f)
        moveTo(18f, 3.5f); verticalLineTo(6.5f); moveTo(16.5f, 5f); horizontalLineTo(19.5f); moveTo(19.5f, 12.5f); verticalLineTo(14.5f); moveTo(18.5f, 13.5f); horizontalLineTo(20.5f)
        moveTo(9f, 3.5f); verticalLineTo(5.5f); moveTo(8f, 4.5f); horizontalLineTo(10f)
    }
    /** A hammer: something being built. */
    val hammer = line("hammer") {
        moveTo(13.5f, 9.5f); lineTo(5f, 18f); arcToRelative(1.6f, 1.6f, 0f, false, false, 2.3f, 2.3f); lineTo(15.8f, 11.8f)
        moveTo(12f, 6.5f); lineTo(15f, 3.5f); lineTo(20.5f, 9f); lineTo(17.5f, 12f); close()
    }
    /** An arrow coming down into a tray: something brought in, or put on the computer. */
    val trayDown = line("trayDown") {
        moveTo(12f, 3.5f); verticalLineTo(13f); moveTo(8.2f, 9.5f); lineTo(12f, 13.3f); lineTo(15.8f, 9.5f)
        moveTo(4f, 14.5f); verticalLineTo(18f); arcToRelative(2f, 2f, 0f, false, false, 2f, 2f); horizontalLineTo(18f); arcToRelative(2f, 2f, 0f, false, false, 2f, -2f); verticalLineTo(14.5f)
    }
    /** A closed book: a method written out. */
    val book = line("book") {
        moveTo(6f, 4f); horizontalLineTo(18.5f); verticalLineTo(17f); horizontalLineTo(6.8f); arcToRelative(1.8f, 1.8f, 0f, false, false, 0f, 3.5f); horizontalLineTo(18.5f)
        moveTo(6f, 4f); arcToRelative(1.5f, 1.5f, 0f, false, false, -1f, 1.5f); verticalLineTo(18.7f); moveTo(9f, 8f); horizontalLineTo(15f)
    }
    /** A clock's face. */
    val clockFace = line("clockFace", 1.6f) { circle(12f, 12f, 8.5f); moveTo(12f, 7.5f); verticalLineTo(12f); lineTo(15f, 13.8f) }

    /** Layers, one on another: a template to build from. */
    val stack = line("stack") {
        moveTo(12f, 3.5f); lineTo(20.5f, 8f); lineTo(12f, 12.5f); lineTo(3.5f, 8f); close()
        moveTo(3.5f, 12f); lineTo(12f, 16.5f); lineTo(20.5f, 12f); moveTo(3.5f, 16f); lineTo(12f, 20.5f); lineTo(20.5f, 16f)
    }
    val plusCircle = line("plusCircle", 1.6f) { circle(12f, 12f, 9f); moveTo(12f, 8f); verticalLineTo(16f); moveTo(8f, 12f); horizontalLineTo(16f) }

    /** The symbol for a tool, by the iOS app's own table (ChatView.toolIcon). */
    fun tool(name: String): ImageVector = when (name) {
        "Read" -> doc
        "Write" -> docPlus
        "Edit", "NotebookEdit" -> pencil
        "Bash" -> terminal
        "Grep", "Glob" -> magnifier
        "WebFetch", "WebSearch" -> globe
        "Task" -> sparkles
        "TodoWrite" -> checklist
        "Workflow" -> branch
        else -> wrench
    }
}
