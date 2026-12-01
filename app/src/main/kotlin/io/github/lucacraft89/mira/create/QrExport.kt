// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import io.github.lucacraft89.mira.core.qrgen.SvgWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** One-line user messages, mapped to string resources by the UI. */
enum class CreateMessage {
    SAVED_TO_HISTORY, FILE_SAVED, EXPORT_FAILED, OUT_OF_MEMORY, NO_APP_TO_SHARE, PRESET_SAVED, PRESET_NAME_REQUIRED,
    LOGO_FAILED,
}

data class UiMessage(val kind: CreateMessage, val savedUri: Uri? = null, val savedMime: String? = null)

/**
 * Turns a cache file into a shareable content Uri. The real implementation needs a
 * FileProvider declared in the manifest (see [FileProviderShareUriProvider]); until that is
 * wired the default [None] makes the UI fall back to SAF-saved files and text sharing.
 */
interface ShareUriProvider {
    val isAvailable: Boolean
    fun uriFor(file: File): Uri?

    object None : ShareUriProvider {
        override val isAvailable = false
        override fun uriFor(file: File): Uri? = null
    }
}

/**
 * `FileProvider.getUriForFile` based provider. Wire it with a manifest `<provider>` whose
 * authority equals [authority] and a `<cache-path name="qr_share" path="qr_share/"/>` paths
 * file; see [QrExporter.SHARE_DIR].
 */
class FileProviderShareUriProvider(private val context: Context, private val authority: String) : ShareUriProvider {
    override val isAvailable = true
    override fun uriFor(file: File): Uri? = try {
        FileProvider.getUriForFile(context, authority, file)
    } catch (e: IllegalArgumentException) {
        null
    }
}

/** What an export needs. */
class ExportSource(
    val ready: BuildOutcome.Ready,
    val logo: Bitmap?,
    val nameHint: String,
)

/** Renders and writes PNG / SVG. All heavy work runs off the main thread. */
class QrExporter(private val context: Context, private val shareUris: ShareUriProvider) {

    suspend fun writePng(out: OutputStream, src: ExportSource, px: Int) = withContext(Dispatchers.Default) {
        val bmp = QrBitmapRenderer.render(src.ready.scene, src.ready.style, src.logo, px)
        try {
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encode failed" }
            out.flush()
        } finally {
            bmp.recycle()
        }
    }

    suspend fun writeSvg(out: OutputStream, src: ExportSource) = withContext(Dispatchers.Default) {
        val href = src.logo?.takeIf { src.ready.style.logo != null }?.let { dataUri(it) }
        val svg = SvgWriter.write(src.ready.matrix, src.ready.style, href, SVG_SIZE_PX)
        out.write(svg.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Writes a PNG to the cache dir and returns its shareable Uri, or null without a provider. */
    suspend fun prepareShareImage(src: ExportSource, px: Int = ExportResolution.Default.px): Uri? {
        if (!shareUris.isAvailable) return null
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, ExportNaming.fileName(src.ready.type, src.nameHint, ExportFormat.PNG, System.currentTimeMillis()))
            file.outputStream().use { writePng(it, src, px) }
            shareUris.uriFor(file)
        }
    }

    suspend fun copyTo(uri: Uri, block: suspend (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("cannot open $uri")
        out.use { block(it) }
    }

    private fun dataUri(logo: Bitmap): String {
        val bos = ByteArrayOutputStream()
        logo.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(bos.toByteArray())
    }

    companion object {
        /** Sub-directory of the app cache dir that share files are written to. */
        const val SHARE_DIR = "qr_share"
        const val SVG_SIZE_PX = 1024
    }
}

object ShareIntents {
    fun image(uri: Uri, mime: String, title: CharSequence?): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title)
    }

    fun text(text: String, title: CharSequence?): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return Intent.createChooser(send, title)
    }

    /** Starts [intent]; returns false when nothing can handle it. */
    fun start(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

/** Compose-facing export actions: SAF save of PNG / SVG, share image, share text. */
@Stable
class QrExportActions internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val exporter: QrExporter,
    private val shareUris: ShareUriProvider,
    private val onMessage: (UiMessage) -> Unit,
) {
    /** Latest export source, refreshed on every recomposition. */
    internal var source: () -> ExportSource? = { null }
    internal lateinit var pngLauncher: ManagedActivityResultLauncher<String, Uri?>
    internal lateinit var svgLauncher: ManagedActivityResultLauncher<String, Uri?>
    private var pending: ExportSource? = null

    var resolution by mutableStateOf(ExportResolution.Default)
    var busy by mutableStateOf(false)
        private set

    /** True when sharing the image itself works (a FileProvider is wired). */
    val canShareImage: Boolean get() = shareUris.isAvailable

    fun savePng() = launchSave(ExportFormat.PNG)
    fun saveSvg() = launchSave(ExportFormat.SVG)

    private fun launchSave(format: ExportFormat) {
        val src = source() ?: return
        pending = src
        val name = ExportNaming.fileName(src.ready.type, src.nameHint, format, System.currentTimeMillis())
        if (format == ExportFormat.PNG) pngLauncher.launch(name) else svgLauncher.launch(name)
    }

    internal fun onPngUri(uri: Uri?) = write(uri, ExportFormat.PNG)
    internal fun onSvgUri(uri: Uri?) = write(uri, ExportFormat.SVG)

    private fun write(uri: Uri?, format: ExportFormat) {
        val src = pending
        pending = null
        if (uri == null || src == null) return
        val px = resolution.px
        scope.launch {
            busy = true
            try {
                exporter.copyTo(uri) { out ->
                    if (format == ExportFormat.PNG) exporter.writePng(out, src, px) else exporter.writeSvg(out, src)
                }
                onMessage(UiMessage(CreateMessage.FILE_SAVED, uri, format.mimeType))
            } catch (e: OutOfMemoryError) {
                onMessage(UiMessage(CreateMessage.OUT_OF_MEMORY))
            } catch (e: Exception) {
                onMessage(UiMessage(CreateMessage.EXPORT_FAILED))
            } finally {
                busy = false
            }
        }
    }

    /** Shares the PNG through a cache file; needs [canShareImage]. */
    fun shareImage(title: CharSequence?) {
        val src = source() ?: return
        if (!shareUris.isAvailable) return
        val px = resolution.px
        scope.launch {
            busy = true
            try {
                val uri = exporter.prepareShareImage(src, px)
                if (uri == null) onMessage(UiMessage(CreateMessage.EXPORT_FAILED))
                else if (!ShareIntents.start(context, ShareIntents.image(uri, ExportFormat.PNG.mimeType, title))) {
                    onMessage(UiMessage(CreateMessage.NO_APP_TO_SHARE))
                }
            } catch (e: OutOfMemoryError) {
                onMessage(UiMessage(CreateMessage.OUT_OF_MEMORY))
            } catch (e: Exception) {
                onMessage(UiMessage(CreateMessage.EXPORT_FAILED))
            } finally {
                busy = false
            }
        }
    }

    fun shareText(title: CharSequence?) {
        val src = source() ?: return
        if (!ShareIntents.start(context, ShareIntents.text(src.ready.text, title))) {
            onMessage(UiMessage(CreateMessage.NO_APP_TO_SHARE))
        }
    }

    /** Shares a file that was just saved through SAF. */
    fun shareSaved(uri: Uri, mime: String, title: CharSequence?) {
        if (!ShareIntents.start(context, ShareIntents.image(uri, mime, title))) {
            onMessage(UiMessage(CreateMessage.NO_APP_TO_SHARE))
        }
    }
}

@Composable
fun rememberQrExportActions(
    source: () -> ExportSource?,
    shareUris: ShareUriProvider,
    onMessage: (UiMessage) -> Unit,
): QrExportActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val actions = remember(context, shareUris) {
        QrExportActions(context, scope, QrExporter(context.applicationContext, shareUris), shareUris, onMessage)
    }
    actions.source = source
    actions.pngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.PNG.mimeType),
    ) { actions.onPngUri(it) }
    actions.svgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.SVG.mimeType),
    ) { actions.onSvgUri(it) }
    return actions
}
