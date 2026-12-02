// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.screenshots

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import io.github.lucacraft89.mira.core.scanner.CameraUiState
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.create.CreateDraft
import io.github.lucacraft89.mira.create.CreateForm
import io.github.lucacraft89.mira.create.CreateScreen
import io.github.lucacraft89.mira.create.InMemoryPresetStore
import io.github.lucacraft89.mira.history.FakeHistoryStore
import io.github.lucacraft89.mira.history.HistoryScreen
import io.github.lucacraft89.mira.scan.CameraPermissionUi
import io.github.lucacraft89.mira.scan.DockCallbacks
import io.github.lucacraft89.mira.scan.DockModels
import io.github.lucacraft89.mira.scan.ScanActions
import io.github.lucacraft89.mira.scan.ScanScreenContent
import io.github.lucacraft89.mira.scan.ScanUiState
import io.github.lucacraft89.mira.ui.theme.MiraTheme
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the REAL app screens (the same composables the app uses) at 1080x2400 for the store listing, with sample
 * data, and writes them to fastlane/metadata/android/<locale>/images/phoneScreenshots/.
 *
 * The camera is not available on the JVM, so the scanner screens are drawn over staged scenes (tools/gen_screenshot_scenes.py)
 * containing real QR codes at known positions; everything else is the app's own UI code.
 *
 * Opt-in: ./gradlew :app:testDebugUnitTest -Pscreenshots
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class StoreScreenshotsBase(private val locale: String) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue("screenshots are opt-in (-Pscreenshots)", System.getProperty("mira.screenshots").orEmpty().isNotEmpty())
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        // Screens contain endless animations (overlay spring, crosshair): drive the clock by hand instead of waiting for
        // idle. This must be set before setContent, which itself waits for idle.
        rule.mainClock.autoAdvance = false
        rule.setContent { MiraTheme { content() } }
        rule.mainClock.advanceTimeBy(2000)
        val dir = File(System.getProperty("mira.screenshots.out")!!, "$locale/images/phoneScreenshots").also { it.mkdirs() }
        rule.onRoot().captureRoboImage(File(dir, name).path)
    }

    private fun scene(name: String): Pair<androidx.compose.ui.graphics.ImageBitmap, List<Triple<String, String, List<Point>>>> {
        val loader = javaClass.classLoader!!
        val bmp = loader.getResourceAsStream("screenshots/$name.jpg")!!.use { BitmapFactory.decodeStream(it) }
        val json = JSONObject(loader.getResourceAsStream("screenshots/scenes.json")!!.bufferedReader().readText()).getJSONObject(name)
        val codes = json.getJSONArray("codes")
        val list = (0 until codes.length()).map { i ->
            val c = codes.getJSONObject(i)
            val pts = c.getJSONArray("corners")
            Triple(c.getString("text"), c.getString("format"), (0 until 4).map { Point(pts.getJSONArray(it).getDouble(0).toFloat(), pts.getJSONArray(it).getDouble(1).toFloat()) })
        }
        return bmp.asImageBitmap() to list
    }

    private fun actions() = ScanActions(
        onOpenHistory = {}, onOpenCreate = {}, onOpenSettings = {}, onViewSize = { _, _ -> }, onPinch = {},
        onTapFocus = { _, _ -> }, onLabelTapped = {}, onTorch = {}, onSwitchCamera = {}, onZoom = {}, onGallery = {},
        onGrantCamera = {}, onOpenAppSettings = {},
        dock = DockCallbacks({}, {}, {}, {}, {}, {}, {}),
    )

    @Composable
    private fun ScanShot(sceneName: String, dockedText: String) {
        val (image, codes) = remember { scene(sceneName) }
        val items = codes.map { (text, format, corners) -> OverlayItem(text, text, format, corners, isDocked = text == dockedText) }
        ScanScreenContent(
            state = ScanUiState(
                phase = if (items.size > 1) OverlayPhase.Multiple else OverlayPhase.Tracking,
                overlays = items,
                dock = DockModels.build(DockedCode(dockedText, "QRCode")),
                camera = CameraUiState(hasFrontCamera = true, torchAvailable = true, zoomRatio = 1f, maxZoomRatio = 8f, bound = true),
                // Compose draws the outlines here; in the app they are rendered into the camera frame instead.
                tuning = TrackingTuning(frameOverlay = false),
            ),
            permission = CameraPermissionUi.Granted,
            surfaceRequest = null,
            snackbarHostState = remember { SnackbarHostState() },
            actions = actions(),
            viewfinderBackdrop = { Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) },
        )
    }

    @Test fun scanLink() = capture("1_scan.png") { ScanShot("scene_url", "https://github.com/LucaCraft89/mira") }

    @Test fun scanSeveralCodes() = capture("2_several_codes.png") { ScanShot("scene_multi", "WIFI:T:WPA;S:Cafe Mira;P:mira-guest-2026;;") }

    @Test fun scanSuspiciousLink() = capture("3_suspicious_link.png") { ScanShot("scene_phish", "http://mybank.com@verify-login.example.net/secure") }

    @Test fun history() {
        val now = System.currentTimeMillis()
        fun entry(id: Long, text: String, format: String, ago: Long, source: HistorySource = HistorySource.Scanned, title: String? = null, pinned: Boolean = false) =
            HistoryEntry(id, text, format, ContentParser.parse(text, format).type.name, source, title, null, pinned, now - ago, now - ago, 1)
        val min = 60_000L
        val hour = 60 * min
        val store = FakeHistoryStore(
            initialEntries = listOf(
                entry(1, "https://github.com/LucaCraft89/mira", "QRCode", 3 * 24 * hour, title = "Mira on GitHub", pinned = true),
                entry(2, "WIFI:T:WPA;S:Cafe Mira;P:mira-guest-2026;;", "QRCode", 12 * min),
                entry(3, "https://www.openstreetmap.org/#map=12/45.4642/9.1900", "QRCode", 70 * min),
                entry(4, "8001120000000", "EAN_13", 26 * hour),
                entry(5, "https://example.com/menu", "QRCode", 28 * hour, source = HistorySource.Created),
                entry(6, "tel:+390212345678", "QRCode", 3 * 24 * hour + hour),
                entry(7, "mailto:hello@example.com?subject=Hello", "QRCode", 3 * 24 * hour + 2 * hour),
            ),
        )
        capture("4_history.png") { HistoryScreen(store = store, onBack = {}, onShowAsQr = {}) }
    }

    @Test fun createStyledCode() {
        val draft = CreateDraft(
            form = CreateForm(url = "https://github.com/LucaCraft89/mira"),
            foreground = 0xFF283593.toInt(),
            dotShape = DotShape.ROUNDED,
            eyeFrameShape = EyeFrameShape.ROUNDED,
            eyeBallShape = EyeBallShape.CIRCLE,
        )
        // The app's decoder is native (zxing-cpp); on the JVM the scannability check uses ZXing's pure-Java reader.
        val decoder = object : QrDecoder {
            override fun decode(argb: IntArray, w: Int, h: Int): String? =
                runCatching { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, argb)))).text }.getOrNull()
        }
        capture("5_create.png") { CreateScreen(onBack = {}, presetStore = remember { InMemoryPresetStore() }, decoder = decoder, initialDraft = draft) }
    }
}

@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
class StoreScreenshotsEn : StoreScreenshotsBase("en-US")

@Config(sdk = [35], qualifiers = "it-rIT-w360dp-h800dp-xxhdpi")
class StoreScreenshotsIt : StoreScreenshotsBase("it-IT")
