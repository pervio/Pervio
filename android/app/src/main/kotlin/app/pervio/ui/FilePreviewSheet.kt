package app.pervio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ServerFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A file of the computer's being looked at on the phone. */
data class FilePreview(val path: String, val state: State = State.Loading) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

    sealed interface State {
        data object Loading : State
        data object Missing : State
        data object TooBig : State
        data object Failed : State
        /** Here: where it was put on the phone, how many bytes it is, and — for text — its words. */
        data class Ready(val kind: ServerFiles.Kind, val file: File, val bytes: Long, val text: String? = null) : State
    }
}

/**
 * The file a reply linked by its path (the iOS app's ServerFilePreview): a
 * picture can be zoomed, a PDF paged through, text scrolled and selected; and
 * anything — those three included — can be handed to another app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilePreviewSheet(preview: FilePreview, onOpenElsewhere: (File) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f).testTag("preview-sheet")) {
            val ready = preview.state as? FilePreview.State.Ready
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Text(preview.name, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.padding(horizontal = 84.dp).testTag("preview-name"))
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("preview-done"))
                if (ready != null) Box(Modifier.align(Alignment.CenterEnd).size(40.dp).clip(RoundedCornerShape(8.dp)).clickable { onOpenElsewhere(ready.file) }.testTag("preview-open-elsewhere"),
                    contentAlignment = Alignment.Center) { Icon(Glyph.arrowUpRight, contentDescription = stringResource(R.string.preview_open_elsewhere), tint = Palette.accent, modifier = Modifier.size(20.dp)) }
            }
            when (val s = preview.state) {
                FilePreview.State.Loading -> Centered {
                    CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(22.dp))
                    Text(stringResource(R.string.preview_loading), color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.testTag("preview-loading"))
                    Text(preview.name, color = Palette.tertiary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                FilePreview.State.Missing -> Problem(stringResource(R.string.preview_missing, preview.path))
                FilePreview.State.TooBig -> Problem(stringResource(R.string.preview_too_big, ServerFiles.MAX_BYTES / 1_000_000))
                FilePreview.State.Failed -> Problem(stringResource(R.string.preview_failed))
                is FilePreview.State.Ready -> when (s.kind) {
                    ServerFiles.Kind.Image -> ImageBody(s.file)
                    ServerFiles.Kind.Pdf -> PdfBody(s.file)
                    ServerFiles.Kind.Text -> SelectionContainer {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(14.dp)) {
                            Text(s.text.orEmpty(), color = Palette.primary, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("preview-text"))
                        }
                    }
                    // Nothing here can show it: said plainly, with the one thing that can be done about it.
                    ServerFiles.Kind.Other -> Centered {
                        Icon(Glyph.doc, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(40.dp))
                        Text(fileSize(s.bytes), color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.testTag("preview-other"))
                        Text(stringResource(R.string.preview_open_elsewhere), color = Palette.accent, fontSize = 15.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpenElsewhere(s.file) }.padding(10.dp).testTag("preview-open-elsewhere-word"))
                    }
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) { content() }

@Composable
private fun Problem(text: String) = Centered {
    Icon(Glyph.doc, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(40.dp))
    Text(text, color = Palette.secondary, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, modifier = Modifier.testTag("preview-problem"))
}

/** A picture, to be looked at closely: two fingers zoom it and move it about; it is never shown smaller than it fits. */
@Composable
private fun ImageBody(file: File) {
    val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { decodeFitting(file, 4096) } }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().clipToBounds().pointerInput(file) {
        detectTransformGestures { _, pan, zoom, _ ->
            scale = (scale * zoom).coerceIn(1f, 8f)
            offset = if (scale == 1f) Offset.Zero else offset + pan
        }
    }, contentAlignment = Alignment.Center) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }.testTag("preview-image"))
        } ?: CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(22.dp))
    }
}

/** A photo from a camera is many times what a phone's screen shows: read at a fraction, so that it is never held whole. */
private fun decodeFitting(file: File, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** A PDF, a page after another down the sheet; each page is drawn when it comes into view, at the width it is shown. */
@Composable
private fun PdfBody(file: File) {
    val renderer = remember(file) { runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }.getOrNull() }
    DisposableEffect(renderer) { onDispose { runCatching { renderer?.close() } } }
    if (renderer == null || renderer.pageCount == 0) return Problem(stringResource(R.string.preview_failed))
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceIn(200, 2400)
        LazyColumn(Modifier.fillMaxSize().testTag("preview-pdf"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(renderer.pageCount, key = { it }) { index ->
                val page by produceState<Bitmap?>(null, file, index, width) {
                    value = withContext(Dispatchers.IO) {
                        // One page at a time: the renderer does not take two at once.
                        synchronized(renderer) {
                            runCatching {
                                renderer.openPage(index).use { p ->
                                    val height = (width.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { b ->
                                        b.eraseColor(android.graphics.Color.WHITE)
                                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                            }.getOrNull()
                        }
                    }
                }
                page?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().testTag("preview-pdf-page")) }
                    ?: Box(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.06f)).padding(vertical = 120.dp))
            }
        }
    }
}
