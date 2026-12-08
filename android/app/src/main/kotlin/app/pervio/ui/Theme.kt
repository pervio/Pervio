package app.pervio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The iOS app's colours, value for value (ios/Sources/PervioApp.swift, `Palette`),
 * so that the two apps are one product to look at. The names are that file's
 * names; a colour changed there is changed here.
 *
 * Dark only, as the iOS app is (it sets `.preferredColorScheme(.dark)`): the
 * phone's own light or dark setting does not change these pages.
 */
object Palette {
    /** Claude terracotta: what can be tapped, what is chosen. */
    val accent = Color(0xFFD97757)
    val accentDeep = Color(0xFFC15F3C)
    /** The page: warm near-black. */
    val bg = Color(0xFF1A1916)
    /** Chips, the input, cards: one step up from the page. */
    val surface = Color(0xFF262421)
    /** The person's own bubble; an elevated chip. */
    val surface2 = Color(0xFF312D28)
    val hairline = Color(0xFF3A3631)
    val midGray = Color(0xFFB0AEA5)

    // The text colours iOS itself supplies on a dark page (`.primary`,
    // `.secondary`, `.tertiary`) and its system red, orange and green.
    val primary = Color(0xFFFFFFFF)
    val secondary = Color(0x99EBEBF5)
    val tertiary = Color(0x4DEBEBF5)
    val red = Color(0xFFFF453A)
    val orange = Color(0xFFFF9F0A)
    val green = Color(0xFF30D158)
}

@Composable
fun PervioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent, onPrimary = Palette.primary, secondary = Palette.accentDeep,
            background = Palette.bg, surface = Palette.surface, surfaceContainer = Palette.surface,
            surfaceContainerHigh = Palette.surface2, surfaceContainerLow = Palette.surface,
            onBackground = Palette.primary, onSurface = Palette.primary, onSurfaceVariant = Palette.secondary,
            outline = Palette.hairline, outlineVariant = Palette.hairline, error = Palette.red,
        ),
        content = content,
    )
}
