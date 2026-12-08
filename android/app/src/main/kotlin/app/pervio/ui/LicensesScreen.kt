package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import app.pervio.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The work of others the Android app is built with, and the licence each
 * comes under: what the app's release build actually carries (its runtime
 * classpath, and what those libraries hold inside them — the FreeType and
 * libc++ in AndroidMath's native code, the three maths fonts, libvterm in
 * termlib's), not what the repository happens to mention. Each licence's
 * text is shipped in the app (assets/licenses, and the two font licences
 * AndroidMath ships in assets/fonts), so it can be read without a network.
 *
 * Put together 2026-11-28 from the licence each library's own published
 * record names, the texts from each project's repository. A library added
 * to the build belongs here too. Only what is necessary (2026-11-29): what
 * the app ships and its licence asks to be named; of AndroidMath's three
 * maths fonts, only the one drawn with.
 */
object OpenSource {
    /** [texts]: the files to show, in order — a NOTICE before the licence it goes with. [terms]: where the terms live, for one whose text is not ours to copy. */
    data class Work(val name: String, val by: String, val license: String, val url: String, val texts: List<String> = emptyList(), val terms: String? = null, val credit: String? = null)

    private const val APACHE = "licenses/apache-2.0.txt"

    val works = listOf(
        Work("AndroidX, Jetpack Compose", "Google", "Apache 2.0", "https://developer.android.com/jetpack/androidx", listOf(APACHE)),
        Work("Material Components for Android", "Google", "Apache 2.0", "https://github.com/material-components/material-components-android", listOf(APACHE)),
        // Firebase's own parts and the transport they send through; two of its parts are Play services' terms, and are listed there.
        Work("Firebase Android SDK", "Google", "Apache 2.0", "https://github.com/firebase/firebase-android-sdk", listOf(APACHE)),
        Work("Google Play services, firebase-iid-interop, firebase-measurement-connector", "Google", "Android Software Development Kit License",
            "https://developers.google.com/android/guides/overview", terms = "https://developer.android.com/studio/terms"),
        Work("Kotlin", "JetBrains", "Apache 2.0", "https://github.com/JetBrains/kotlin", listOf("licenses/notice-kotlin.txt", APACHE)),
        Work("kotlinx.coroutines", "JetBrains", "Apache 2.0", "https://github.com/Kotlin/kotlinx.coroutines", listOf("licenses/notice-kotlinx-coroutines.txt", APACHE)),
        Work("kotlinx.serialization", "JetBrains", "Apache 2.0", "https://github.com/Kotlin/kotlinx.serialization", listOf("licenses/notice-kotlinx-serialization.txt", APACHE)),
        Work("JetBrains Java Annotations", "JetBrains", "Apache 2.0", "https://github.com/JetBrains/java-annotations", listOf(APACHE)),
        Work("sshj", "sshj contributors", "Apache 2.0", "https://github.com/hierynomus/sshj", listOf("licenses/notice-sshj.txt", APACHE)),
        Work("asn-one", "Jeroen van Erp", "Apache 2.0", "https://github.com/hierynomus/asn-one", listOf(APACHE)),
        Work("Bouncy Castle", "The Legion of the Bouncy Castle", "MIT", "https://www.bouncycastle.org", listOf("licenses/bouncycastle.txt")),
        Work("SLF4J", "QOS.ch", "MIT", "https://www.slf4j.org", listOf("licenses/mit-slf4j.txt")),
        Work("termlib", "ConnectBot", "Apache 2.0", "https://github.com/connectbot/termlib", listOf(APACHE)),
        Work("libvterm", "Paul Evans", "MIT", "https://www.leonerd.org.uk/code/libvterm/", listOf("licenses/mit-libvterm.txt")),
        // AndroidMath is a port of iosMath to Android, and carries its work: both notices.
        Work("AndroidMath, iosMath", "AndroidMath, MathChat", "MIT", "https://github.com/gregcockroft/AndroidMath", listOf("licenses/mit-androidmath.txt", "licenses/mit-iosmath.txt")),
        Work("FreeType", "The FreeType Project", "FreeType License", "https://freetype.org", listOf("licenses/freetype-ftl.txt"),
            credit = "Portions of this software are copyright © 2024 The FreeType Project (www.freetype.org). All rights reserved."),
        Work("freetype-jni", "Martín Lombardo", "MIT", "https://github.com/mlomb/freetype-jni", listOf("licenses/mit-freetype-jni.txt")),
        // The one maths font the app draws with (MathText.kt). AndroidMath packs two more it never uses; their licence files ship beside them.
        Work("Latin Modern Math", "B. Jackowski, P. Strzelczyk, P. Pianowski", "GUST Font License", "https://www.gust.org.pl/projects/e-foundry/lm-math", listOf("fonts/GUST-FONT-LICENSE.txt")),
        Work("libc++", "The LLVM Project", "Apache 2.0 with LLVM Exceptions", "https://libcxx.llvm.org", listOf("licenses/llvm-libcxx.txt")),
        Work("Okio", "Square", "Apache 2.0", "https://github.com/square/okio", listOf(APACHE)),
        Work("Guava (listenablefuture)", "Google", "Apache 2.0", "https://github.com/google/guava", listOf(APACHE)),
        Work("Error Prone annotations", "Google", "Apache 2.0", "https://github.com/google/error-prone", listOf(APACHE)),
        Work("JSpecify", "The JSpecify Authors", "Apache 2.0", "https://jspecify.dev", listOf(APACHE)),
        Work("javax.inject", "The JSR-330 Expert Group", "Apache 2.0", "https://github.com/javax-inject/javax-inject", listOf(APACHE)),
        Work("Protocol Buffers", "Google", "BSD 3-Clause", "https://github.com/protocolbuffers/protobuf", listOf("licenses/bsd-protobuf.txt")),
        // The marks for Claude Code, Codex and Cursor (res/drawable/agent_*.xml) are the iOS app's, drawn from lobe-icons.
        Work("lobe-icons", "LobeHub", "MIT", "https://github.com/lobehub/lobe-icons", listOf("licenses/mit-lobe-icons.txt")),
    )
}

/**
 * The open-source licences, reached from Settings: one row per work — its
 * name, who made it, its licence — and tapped, the licence itself, as written.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val work = OpenSource.works.firstOrNull { it.name == open }
    if (work != null) {
        BackHandler { open = null }
        LicenseText(work) { open = null }
        return
    }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("licenses-page")) {
        PageBar(stringResource(R.string.licenses_title), "licenses-back", onBack)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
            Text(stringResource(R.string.licenses_note), color = Palette.secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) {
                OpenSource.works.forEachIndexed { i, w ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                    Row(Modifier.fillMaxWidth().clickable { open = w.name }.padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag("license-row"),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(w.name, color = Palette.primary, fontSize = 16.sp)
                            Text("${w.by} · ${w.license}", color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                        Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

/** One work's licence: where it comes from, the credit it asks for, then each text it is shipped under, in a fixed-width face and selectable. */
@Composable
private fun LicenseText(work: OpenSource.Work, onBack: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState(emptyList<String>(), work) {
        value = withContext(Dispatchers.IO) { work.texts.map { path -> runCatching { context.assets.open(path).use { it.readBytes().decodeToString() } }.getOrDefault("") } }
    }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("license-page")) {
        PageBar(work.name, "license-back", onBack)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${work.by} · ${work.license}", color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            val browser = LocalUriHandler.current
            Text(work.url, color = Palette.accent, fontSize = 13.sp, modifier = Modifier.clickable { runCatching { browser.openUri(work.url) } }.testTag("license-url"))
            work.credit?.let { Text(it, color = Palette.primary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("license-credit")) }
            work.terms?.let { Text(stringResource(R.string.licenses_terms, it), color = Palette.primary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("license-terms")) }
            // The texts are written in lines of about 78 characters, wider than a phone: each line is kept whole and the text slides sideways.
            SelectionContainer(Modifier.horizontalScroll(rememberScrollState())) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (t in texts) Text(t.trim('\n'), color = Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, softWrap = false,
                        modifier = Modifier.testTag("license-text"))
                }
            }
        }
    }
}
