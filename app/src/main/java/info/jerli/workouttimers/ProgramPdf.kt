package info.jerli.workouttimers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** The single, global program description: a PDF copied into the app's private storage. */
object ProgramPdf {
    const val MAX_BYTES = 30 * 1024 * 1024

    fun file(context: Context) = File(context.filesDir, "program.pdf")

    /** True if [f] opens as a PDF with at least one page. Throws nothing. */
    fun isValid(f: File): Boolean = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { it.pageCount > 0 }
        }
    }.getOrDefault(false)
}

/**
 * A PdfRenderer is not thread-safe and has one open page at a time: every access goes through [lock].
 * [close] never blocks the caller: later renders are cancelled at once and the renderer is closed after the
 * render in progress (if any) ends.
 */
private class PdfDoc(file: File) {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val lock = ReentrantLock()
    @Volatile private var closed = false
    val pageCount = renderer.pageCount

    suspend fun render(index: Int, widthPx: Int): Bitmap = withContext(Dispatchers.Default) {
        if (closed) throw CancellationException("PDF closed") // queued renders give up without waiting for the lock
        lock.withLock {
            if (closed) throw CancellationException("PDF closed")
            renderer.openPage(index).use { page ->
                var w = widthPx.coerceIn(1, MAX_BITMAP_WIDTH)
                var h = (w.toLong() * page.height / page.width).coerceAtLeast(1)
                if (w * h > MAX_BITMAP_PIXELS) { // tall/narrow pages: shrink both sides to the pixel budget
                    val k = Math.sqrt(MAX_BITMAP_PIXELS.toDouble() / (w * h))
                    w = (w * k).toInt().coerceAtLeast(1)
                    h = (h * k).toLong().coerceAtLeast(1)
                }
                Bitmap.createBitmap(w, h.toInt(), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(AndroidColor.WHITE) // pages are transparent by default
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    /** Returns at once (it is called from the UI thread); the renderer is closed once a running render ends. */
    fun close() {
        closed = true
        closer.launch {
            lock.withLock {
                try { renderer.close() } catch (_: Exception) {}
                try { fd.close() } catch (_: Exception) {}
            }
        }
    }

    companion object {
        const val MAX_BITMAP_WIDTH = 2400
        const val MAX_BITMAP_PIXELS = 8_000_000L // ~32 MB per page bitmap, whatever the aspect ratio
        private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** Reader for the program PDF: pages fit the width, double-tap toggles a 2x zoom (scroll sideways when zoomed). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgramScreen(onClose: () -> Unit, onReplace: () -> Unit, onRemove: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    BackHandler { onClose() }
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Guide") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Replace PDF") }, onClick = { menu = false; onReplace() })
                            DropdownMenuItem(text = { Text("Remove PDF") }, onClick = { menu = false; onRemove() })
                        }
                    }
                },
            )
        },
    ) { pad ->
        val doc by produceState<Result<PdfDoc>?>(null) {
            value = withContext(Dispatchers.IO) { runCatching { PdfDoc(ProgramPdf.file(context)) } }
        }
        val current = doc // captured: reading the state inside onDispose would close the new doc
        DisposableEffect(current) { onDispose { current?.getOrNull()?.close() } }
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
            val d = doc
            when {
                d == null -> Text("Loading…")
                d.isFailure -> Text("This PDF could not be opened.", Modifier.padding(16.dp))
                else -> PdfPages(d.getOrThrow())
            }
        }
    }
}

@Composable
private fun PdfPages(doc: PdfDoc) {
    var zoomed by remember { mutableStateOf(false) }
    val factor = if (zoomed) 2f else 1f
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoomed = !zoomed }) },
    ) {
        val viewWidth = maxWidth
        val widthPx = with(LocalDensity.current) { (viewWidth * factor).roundToPx() }
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(
                Modifier.width(viewWidth * factor),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items((0 until doc.pageCount).toList(), key = { it }) { i ->
                    val bmp by produceState<Bitmap?>(null, i, widthPx) {
                        val b = doc.render(i, widthPx)
                        value = b
                        awaitDispose { value = null; b.recycle() }
                    }
                    bmp?.let { Image(it.asImageBitmap(), contentDescription = "Page ${i + 1}", modifier = Modifier.width(viewWidth * factor).aspectRatio(it.width.toFloat() / it.height)) }
                        ?: Box(Modifier.width(viewWidth * factor).aspectRatio(0.7f))
                }
            }
        }
    }
}
